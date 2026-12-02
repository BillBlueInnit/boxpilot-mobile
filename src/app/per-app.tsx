import { useEffect, useMemo, useRef, useState } from 'react';
import { FlatList, Image, Pressable, StyleSheet, Text, View } from 'react-native';

import Native, { type PerAppMode } from '../../modules/boxpilot-core';
import { useT } from '@/core/hooks';
import { reloadCore } from '@/core/store';
import { Icon } from '@/ui/icons';
import { EmptyState, Screen, Segmented } from '@/ui/kit';
import { WIDE_MAX_WIDTH, useLayout } from '@/ui/layout';
import { usePalette } from '@/ui/theme';

type InstalledApp = { package: string; label: string };
type AppRowItem = { kind: 'single'; app: InstalledApp; index: number } | { kind: 'pair'; apps: InstalledApp[]; rowIndex: number };

const MODES: PerAppMode[] = ['all', 'include', 'exclude'];

/** App icons load lazily and stay cached for the session. */
const icons = new Map<string, Promise<string | null>>();

function AppIcon({ pkg }: { pkg: string }) {
  const [uri, setUri] = useState<string | null>(null);
  useEffect(() => {
    let alive = true;
    let pending = icons.get(pkg);
    if (!pending) {
      pending = Native.appIcon(pkg).catch(() => null);
      icons.set(pkg, pending);
    }
    void pending.then((v) => alive && setUri(v));
    return () => {
      alive = false;
    };
  }, [pkg]);
  return uri ? <Image source={{ uri }} style={{ width: 40, height: 40 }} /> : <View style={{ width: 40, height: 40 }} />;
}

/** Per-app proxy (Android): which apps the VPN carries. */
export default function PerApp() {
  const t = useT();
  const palette = usePalette();
  const { tablet, twoPane, gutter } = useLayout();
  const [saved] = useState(() => Native.perApp());
  const [mode, setMode] = useState<PerAppMode>(saved.mode);
  const [selected, setSelected] = useState<string[]>(saved.packages);
  const [apps, setApps] = useState<InstalledApp[] | null>(null);
  const [filter, setFilter] = useState('');
  const apply = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    void Native.apps().then(setApps, () => setApps([]));
    return () => {
      // Apply a pending change right away when leaving the page.
      if (apply.current) {
        clearTimeout(apply.current);
        reloadCore();
      }
    };
  }, []);

  /** Saves at once; the running core reloads after a pause, so ticking several apps costs one reload. */
  const changed = (nextMode: PerAppMode, nextSelected: string[]) => {
    setMode(nextMode);
    setSelected(nextSelected);
    Native.setPerApp(nextMode, nextSelected);
    if (apply.current) clearTimeout(apply.current);
    apply.current = setTimeout(() => {
      apply.current = null;
      reloadCore();
    }, 2000);
  };

  const shown = useMemo(() => {
    const f = filter.toLowerCase();
    return (apps ?? [])
      .filter((a) => f === '' || a.label.toLowerCase().includes(f) || a.package.includes(f))
      // Selected apps first, so the choice is easy to review.
      .sort((a, b) => Number(selected.includes(b.package)) - Number(selected.includes(a.package)));
  }, [apps, filter, selected]);

  const listItems = useMemo<AppRowItem[]>(() => {
    if (mode === 'all') return [];
    if (twoPane) {
      const out: AppRowItem[] = [];
      for (let i = 0; i < shown.length; i += 2) {
        out.push({ kind: 'pair', apps: shown.slice(i, i + 2), rowIndex: i });
      }
      return out;
    }
    return shown.map((app, index) => ({ kind: 'single', app, index }));
  }, [mode, twoPane, shown]);

  const togglePkg = (pkg: string) => {
    const checked = selected.includes(pkg);
    changed(mode, checked ? selected.filter((p) => p !== pkg) : [...selected, pkg]);
  };

  return (
    <Screen
      title={t('perapp.title')}
      wide
      scroll={false}
      search={mode === 'all' ? undefined : { placeholder: t('perapp.search'), onChange: setFilter }}>
      <FlatList
        data={listItems}
        keyExtractor={(it) => (it.kind === 'single' ? it.app.package : `pair-${it.rowIndex}`)}
        contentInsetAdjustmentBehavior="automatic"
        keyboardDismissMode="on-drag"
        contentContainerStyle={{
          paddingBottom: 32,
          width: '100%',
          maxWidth: tablet ? WIDE_MAX_WIDTH : undefined,
          alignSelf: 'center',
        }}
        ListHeaderComponent={
          <View style={{ marginHorizontal: gutter, marginTop: 8 }}>
            <View style={{ maxWidth: tablet ? 480 : undefined }}>
              <Segmented
                labels={[t('perapp.mode_all'), t('perapp.mode_include'), t('perapp.mode_exclude')]}
                index={MODES.indexOf(mode)}
                onChange={(i) => changed(MODES[i], selected)}
              />
            </View>
            <Text style={{ fontSize: 13, lineHeight: 18, color: palette.secondary, margin: 12 }}>
              {`${t(`perapp.desc_${mode}`)} ${t('perapp.applies')}`}
            </Text>
            {mode === 'all' ? null : (
              <Text style={{ fontSize: 13, color: palette.secondary, marginLeft: 12, marginBottom: 8 }}>
                {t('perapp.selected', [selected.length])}
              </Text>
            )}
          </View>
        }
        ListEmptyComponent={
          mode !== 'all' && apps == null ? <EmptyState icon="apps" title={t('perapp.loading')} /> : undefined
        }
        renderItem={({ item }) => {
          if (item.kind === 'pair') {
            return (
              <View style={{ flexDirection: 'row', gap: 10, paddingHorizontal: gutter, marginBottom: 10 }}>
                {item.apps.map((app) => {
                  const checked = selected.includes(app.package);
                  return (
                    <View
                      key={app.package}
                      style={{
                        flex: 1,
                        minWidth: 0,
                        backgroundColor: palette.card,
                        borderRadius: 16,
                        borderWidth: 1.5,
                        borderColor: checked ? palette.accent : 'transparent',
                        overflow: 'hidden',
                      }}>
                      <Pressable
                        onPress={() => togglePkg(app.package)}
                        android_ripple={{ color: palette.fill }}
                        style={{
                          flexDirection: 'row',
                          alignItems: 'center',
                          paddingLeft: 14,
                          paddingRight: 8,
                          paddingVertical: 10,
                        }}>
                        <AppIcon pkg={app.package} />
                        <View style={{ flex: 1, minWidth: 0, marginLeft: 14 }}>
                          <Text numberOfLines={1} style={{ fontSize: 15, fontWeight: '500', color: palette.text }}>
                            {app.label}
                          </Text>
                          <Text numberOfLines={1} style={{ fontSize: 12, color: palette.secondary, marginTop: 2 }}>
                            {app.package}
                          </Text>
                        </View>
                        <Icon
                          name={checked ? 'checked' : 'unchecked'}
                          size={22}
                          color={checked ? palette.accent : palette.secondary}
                          style={{ margin: 6 }}
                        />
                      </Pressable>
                    </View>
                  );
                })}
                {item.apps.length === 1 ? <View style={{ flex: 1 }} /> : null}
              </View>
            );
          }

          const { app, index } = item;
          const checked = selected.includes(app.package);
          return (
            <View
              style={{
                marginHorizontal: gutter,
                backgroundColor: palette.card,
                borderTopLeftRadius: index === 0 ? 24 : 0,
                borderTopRightRadius: index === 0 ? 24 : 0,
                borderBottomLeftRadius: index === shown.length - 1 ? 24 : 0,
                borderBottomRightRadius: index === shown.length - 1 ? 24 : 0,
                overflow: 'hidden',
              }}>
              {index > 0 ? (
                <View style={{ height: StyleSheet.hairlineWidth, backgroundColor: palette.separator, marginLeft: 72 }} />
              ) : null}
              <Pressable
                onPress={() => togglePkg(app.package)}
                android_ripple={{ color: palette.fill }}
                style={{ flexDirection: 'row', alignItems: 'center', paddingLeft: 16, paddingRight: 8, paddingVertical: 8 }}>
                <AppIcon pkg={app.package} />
                <View style={{ flex: 1, marginLeft: 16 }}>
                  <Text numberOfLines={1} style={{ fontSize: 16, color: palette.text }}>
                    {app.label}
                  </Text>
                  <Text numberOfLines={1} style={{ fontSize: 13, color: palette.secondary, marginTop: 2 }}>
                    {app.package}
                  </Text>
                </View>
                <Icon
                  name={checked ? 'checked' : 'unchecked'}
                  size={24}
                  color={checked ? palette.accent : palette.secondary}
                  style={{ margin: 8 }}
                />
              </Pressable>
            </View>
          );
        }}
      />
    </Screen>
  );
}
