// Material 3 Navigation Rail (portrait Pad) & Expanded Sidebar (landscape Pad)
// mirroring the desktop app's 7-destination sidebar on Android large screens.

import * as Application from 'expo-application';
import { type Href, usePathname, useRouter, useSegments } from 'expo-router';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useT } from '@/core/hooks';
import { enabledNodes, isBusy, isRunning, toggle, useStore } from '@/core/store';
import { selectionHaptic } from './anim';
import { Icon, type IconName } from './icons';
import { Spinner } from './kit';
import { useLayout } from './layout';
import { usePalette } from './theme';

type NavId = 'home' | 'proxies' | 'subscriptions' | 'rules' | 'connections' | 'logs' | 'settings';

const NAV_ITEMS: {
  id: NavId;
  label: string;
  icon: IconName;
  selected: IconName;
  href: Href;
  tab: boolean;
}[] = [
  { id: 'home', label: 'nav.home', icon: 'home', selected: 'homeFilled', href: '/(tabs)/(home)', tab: true },
  { id: 'proxies', label: 'nav.proxies', icon: 'proxies', selected: 'proxies', href: '/(tabs)/proxies', tab: true },
  {
    id: 'subscriptions',
    label: 'nav.subscriptions',
    icon: 'subscriptions',
    selected: 'subscriptionsFilled',
    href: '/(tabs)/subscriptions',
    tab: true,
  },
  { id: 'rules', label: 'nav.rules', icon: 'rules', selected: 'rules', href: '/rules', tab: false },
  {
    id: 'connections',
    label: 'nav.connections',
    icon: 'connections',
    selected: 'connections',
    href: '/connections',
    tab: false,
  },
  { id: 'logs', label: 'nav.logs', icon: 'logs', selected: 'logs', href: '/logs', tab: false },
  { id: 'settings', label: 'nav.settings', icon: 'settings', selected: 'settingsFilled', href: '/(tabs)/settings', tab: true },
];

function resolveActive(pathname: string, segments: string[]): NavId {
  if (pathname.startsWith('/rules') || pathname.startsWith('/custom-rules')) return 'rules';
  if (pathname.startsWith('/connections')) return 'connections';
  if (pathname.startsWith('/logs')) return 'logs';
  if (pathname.startsWith('/subscription')) return 'subscriptions';
  if (pathname.startsWith('/settings-') || pathname.startsWith('/per-app') || pathname.startsWith('/licenses')) {
    return 'settings';
  }
  const tab = segments[0] === '(tabs)' ? segments[1] : undefined;
  if (tab === 'proxies') return 'proxies';
  if (tab === 'subscriptions') return 'subscriptions';
  if (tab === 'settings') return 'settings';
  return 'home';
}

export function TabletRail() {
  const t = useT();
  const palette = usePalette();
  const insets = useSafeAreaInsets();
  const router = useRouter();
  const pathname = usePathname();
  const segments = useSegments();
  const { railExpanded, railWidth } = useLayout();

  const status = useStore((s) => s.status);
  const subCount = useStore((s) => s.subscriptions.length + (s.local ? 1 : 0));
  const ruleCount = useStore((s) => s.ruleProviders.length);
  const nodes = useStore(enabledNodes);

  const running = isRunning(status);
  const busy = isBusy(status);
  const active = resolveActive(pathname, segments);
  const onRootStack = segments[0] !== '(tabs)';

  const statusColor =
    status.state === 'running'
      ? palette.good
      : status.state === 'starting' || status.state === 'stopping'
        ? palette.fair
        : status.state === 'failed'
          ? palette.bad
          : palette.secondary;

  const statusLabel =
    status.state === 'running'
      ? t('status.connected')
      : status.state === 'starting'
        ? t('status.connecting')
        : status.state === 'stopping'
          ? t('status.disconnecting')
          : status.state === 'failed'
            ? t('status.failed')
            : t('status.disconnected');

  const navigateTo = (item: (typeof NAV_ITEMS)[number]) => {
    if (active === item.id) return;
    selectionHaptic();
    if (item.tab) {
      router.navigate(item.href);
    } else if (onRootStack) {
      router.replace(item.href);
    } else {
      router.push(item.href);
    }
  };

  const onStatusPress = () => {
    selectionHaptic();
    if (nodes === 0 && !running) {
      router.push('/edit-subscription');
    } else {
      toggle();
    }
  };

  const version = Application.nativeApplicationVersion ? `v${Application.nativeApplicationVersion}` : '';

  return (
    <View
      style={{
        width: railWidth + insets.left,
        paddingLeft: insets.left,
        paddingTop: Math.max(insets.top, 14),
        paddingBottom: Math.max(insets.bottom, 14),
        backgroundColor: palette.card,
        borderRightWidth: StyleSheet.hairlineWidth,
        borderRightColor: palette.separator,
      }}>
      {/* Brand header on expanded landscape Pad */}
      {railExpanded ? (
        <View style={{ paddingHorizontal: 18, paddingTop: 4, paddingBottom: 14 }}>
          <Text style={{ fontSize: 18, fontWeight: '700', color: palette.text }}>BoxPilot</Text>
          {version ? <Text style={{ fontSize: 12, color: palette.secondary, marginTop: 1 }}>{version}</Text> : null}
        </View>
      ) : null}

      <ScrollView
        showsVerticalScrollIndicator={false}
        contentContainerStyle={{
          paddingHorizontal: railExpanded ? 10 : 8,
          gap: railExpanded ? 4 : 8,
          paddingTop: railExpanded ? 0 : 4,
        }}>
        {NAV_ITEMS.map((item) => {
          const isSelected = active === item.id;
          const badge =
            item.id === 'subscriptions' && subCount > 0
              ? subCount
              : item.id === 'rules' && ruleCount > 0
                ? ruleCount
                : null;
          const label = t(item.label);

          if (railExpanded) {
            return (
              <Pressable
                key={item.id}
                accessibilityRole="tab"
                accessibilityState={{ selected: isSelected }}
                accessibilityLabel={label}
                onPress={() => navigateTo(item)}
                android_ripple={{ color: palette.fill }}
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  height: 46,
                  paddingHorizontal: 14,
                  borderRadius: 23,
                  gap: 12,
                  backgroundColor: isSelected ? palette.fill : 'transparent',
                  overflow: 'hidden',
                }}>
                <Icon
                  name={isSelected ? item.selected : item.icon}
                  size={21}
                  color={isSelected ? palette.accent : palette.secondary}
                />
                <Text
                  numberOfLines={1}
                  style={{
                    flex: 1,
                    fontSize: 14,
                    fontWeight: isSelected ? '600' : '500',
                    color: isSelected ? palette.text : palette.secondary,
                  }}>
                  {label}
                </Text>
                {badge != null ? (
                  <Text style={{ fontSize: 12, fontWeight: '600', color: palette.secondary }}>{badge}</Text>
                ) : null}
              </Pressable>
            );
          }

          return (
            <Pressable
              key={item.id}
              accessibilityRole="tab"
              accessibilityState={{ selected: isSelected }}
              accessibilityLabel={label}
              onPress={() => navigateTo(item)}
              style={{ alignItems: 'center', paddingVertical: 2 }}>
              <View
                style={{
                  width: 54,
                  height: 32,
                  borderRadius: 16,
                  backgroundColor: isSelected ? palette.fill : 'transparent',
                  alignItems: 'center',
                  justifyContent: 'center',
                }}>
                <Icon
                  name={isSelected ? item.selected : item.icon}
                  size={21}
                  color={isSelected ? palette.accent : palette.secondary}
                />
              </View>
              <Text
                numberOfLines={1}
                style={{
                  fontSize: 11,
                  fontWeight: isSelected ? '600' : '500',
                  color: isSelected ? palette.text : palette.secondary,
                  marginTop: 3,
                }}>
                {label}
              </Text>
            </Pressable>
          );
        })}
      </ScrollView>

      {/* Bottom live connection status pill (matching desktop sidebar footer) */}
      <View style={{ paddingHorizontal: railExpanded ? 10 : 12, paddingTop: 8 }}>
        <Pressable
          testID="rail-connect"
          accessibilityRole="button"
          accessibilityLabel={running ? t('btn.disconnect') : t('btn.connect')}
          onPress={onStatusPress}
          android_ripple={{ color: palette.fill }}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: railExpanded ? 'flex-start' : 'center',
            gap: 8,
            height: 44,
            paddingHorizontal: railExpanded ? 14 : 0,
            borderRadius: 22,
            backgroundColor: running ? palette.accent : palette.fill,
            overflow: 'hidden',
          }}>
          {busy ? (
            <Spinner size={16} />
          ) : railExpanded ? (
            <View
              style={{
                width: 9,
                height: 9,
                borderRadius: 4.5,
                backgroundColor: running ? palette.onAccent : statusColor,
              }}
            />
          ) : (
            <Icon name="power" size={20} color={running ? palette.onAccent : palette.text} />
          )}
          {railExpanded ? (
            <Text
              numberOfLines={1}
              style={{
                flex: 1,
                fontSize: 13,
                fontWeight: '600',
                color: running ? palette.onAccent : palette.text,
              }}>
              {statusLabel}
            </Text>
          ) : null}
        </Pressable>
      </View>
    </View>
  );
}
