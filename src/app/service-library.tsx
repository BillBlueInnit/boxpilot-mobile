import { useCallback, useEffect, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { SERVICE_CATEGORIES, type ServicePreset, engine } from '@/core/engine';
import { useT } from '@/core/hooks';
import { targetLabel, targetTint } from '@/core/rules-ui';
import { attempt, useStore } from '@/core/store';
import { selectionHaptic } from '@/ui/anim';
import { Icon } from '@/ui/icons';
import { Screen, Section } from '@/ui/kit';
import { useLayout } from '@/ui/layout';
import { isIOS, usePalette } from '@/ui/theme';

/** Curated popular service rule-sets: one-click add/remove matching desktop ServiceLibraryView. */
export default function ServiceLibrary() {
  const t = useT();
  const palette = usePalette();
  const { gutter } = useLayout();
  const providers = useStore((s) => s.ruleProviders);
  const [presets, setPresets] = useState<ServicePreset[]>([]);

  const reload = useCallback(() => {
    void engine.servicePresets().then(setPresets, () => setPresets([]));
  }, []);

  useEffect(() => {
    reload();
  }, [providers, reload]);

  const togglePreset = async (preset: ServicePreset) => {
    const next = !preset.added;
    selectionHaptic();
    setPresets((list) => list.map((p) => (p.id === preset.id ? { ...p, added: next } : p)));
    if (next) {
      await attempt(engine.addServicePreset(preset.id));
    } else {
      await attempt(engine.removeServicePreset(preset.id));
    }
    reload();
  };

  return (
    <Screen title={t('rules.library_title')} modal dismissLabel={t('btn.done')}>
      <Text
        style={{
          fontSize: 13,
          lineHeight: 18,
          color: palette.secondary,
          marginHorizontal: gutter + 16,
          marginTop: 8,
        }}>
        {t('rules.library_desc')}
      </Text>

      {SERVICE_CATEGORIES.map((category) => {
        const items = presets.filter((p) => p.category === category);
        if (items.length === 0) return null;
        return (
          <Section key={category} header={t(`cat.${category}`)}>
            {items.map((preset, idx) => {
              const tint = targetTint(palette, preset.default_target);
              return (
                <View key={preset.id}>
                  {idx > 0 && !isIOS ? (
                    <View
                      style={{ height: StyleSheet.hairlineWidth, backgroundColor: palette.separator, marginHorizontal: 16 }}
                    />
                  ) : null}
                  <View
                    testID={`svc-${preset.id}`}
                    style={{
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: 12,
                      paddingHorizontal: 16,
                      paddingVertical: 12,
                    }}>
                    <View style={{ flex: 1, minWidth: 0 }}>
                      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                        <Text style={{ fontSize: 16, fontWeight: '500', color: palette.text }}>
                          {t(`svc.${preset.id}`)}
                        </Text>
                        <View
                          style={{
                            paddingHorizontal: 8,
                            paddingVertical: 2,
                            borderRadius: 999,
                            backgroundColor: palette.fill,
                          }}>
                          <Text style={{ fontSize: 11, fontWeight: '600', color: tint }}>
                            {targetLabel(preset.default_target)}
                          </Text>
                        </View>
                      </View>
                      <Text numberOfLines={2} style={{ fontSize: 13, lineHeight: 18, color: palette.secondary, marginTop: 3 }}>
                        {t(`svc.${preset.id}_desc`)}
                      </Text>
                    </View>

                    <Pressable
                      accessibilityRole="button"
                      accessibilityLabel={preset.added ? t('rules.added_tag') : t('btn.add')}
                      onPress={() => void togglePreset(preset)}
                      style={({ pressed }) => ({
                        flexDirection: 'row',
                        alignItems: 'center',
                        gap: 5,
                        paddingHorizontal: 12,
                        paddingVertical: 7,
                        borderRadius: 999,
                        backgroundColor: preset.added ? palette.fill : palette.accent,
                        opacity: pressed ? 0.75 : 1,
                      })}>
                      <Icon
                        name={preset.added ? 'check' : 'add'}
                        size={15}
                        color={preset.added ? palette.accent : palette.onAccent}
                      />
                      <Text
                        style={{
                          fontSize: 13,
                          fontWeight: '600',
                          color: preset.added ? palette.accent : palette.onAccent,
                        }}>
                        {preset.added ? t('rules.added_tag') : t('btn.add')}
                      </Text>
                    </Pressable>
                  </View>
                </View>
              );
            })}
          </Section>
        );
      })}
    </Screen>
  );
}
