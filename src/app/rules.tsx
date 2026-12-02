import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  FlatList,
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';

import Native from '../../modules/boxpilot-core';
import {
  CUSTOM_RULE_KINDS,
  CUSTOM_RULE_QUICK_KINDS,
  type CustomRule,
  type CustomRuleGroup,
  type CustomRuleKind,
  RULE_PROFILES,
  type RuleProfileId,
  type RuleProvider,
  engine,
} from '@/core/engine';
import { formatAgo, outboundLabel } from '@/core/format';
import { useT, useTick } from '@/core/hooks';
import {
  OWN_GROUP_VALUE,
  extraTargetGroups,
  kindLabel,
  kindPlaceholder,
  profileMeta,
  providerSummary,
  providerTargetLabel,
  providerTitle,
  targetLabel,
  targetTint,
} from '@/core/rules-ui';
import { attempt, focusProxyGroup, notify, settingOf, updateSettings, useStore } from '@/core/store';
import { AnimatedChevron, configureLayoutMotion, lightHaptic, selectionHaptic } from '@/ui/anim';
import { askChoice, askConfirm } from '@/ui/dialogs';
import { Icon, type IconName } from '@/ui/icons';
import { Button, Card, Chip, ChoiceRow, EmptyState, Row, Screen, Segmented, Spinner, SwitchRow, TextRow, Toggle } from '@/ui/kit';
import { useLayout } from '@/ui/layout';
import { isIOS, usePalette } from '@/ui/theme';

type CustomViewMode = 'visual' | 'text';
const UNGROUPED_ID = '__ungrouped__';

const MONO_KINDS = new Set<CustomRuleKind>([
  'IP-CIDR',
  'SRC-IP-CIDR',
  'DST-PORT',
  'DOMAIN-REGEX',
  'PROCESS-PATH',
]);

/**
 * Unified Rules page matching the desktop app 1:1:
 * One-click setups → ① Custom rules (inline visual quick-add, Ungrouped priority zone,
 * collapsible Custom Rule Groups, and live CustomRule.list text mode) →
 * ② Routing rule-sets (with inline toolbar & multi-select bulk actions) →
 * ③ Default fallback → Collapsible Advanced rule sources.
 */
export default function Rules() {
  const t = useT();
  const palette = usePalette();
  const router = useRouter();
  const { tablet, wideTwoPane, gutter } = useLayout();

  const settings = useStore((s) => s.settings);
  const providers = useStore((s) => s.ruleProviders);
  const groups = useStore((s) => s.groups);
  const storeCustomGroups = useStore((s) => s.customRuleGroups);
  const perApp = useStore((s) => s.host?.perApp ?? false);

  const [activeProfile, setActiveProfile] = useState<RuleProfileId | null>(null);
  const [rules, setRules] = useState<CustomRule[]>([]);
  const [customGroups, setCustomGroups] = useState<CustomRuleGroup[]>(storeCustomGroups);

  // Section ① Custom rules state
  const [customMode, setCustomMode] = useState<CustomViewMode>('visual');
  const [quickKind, setQuickKind] = useState<CustomRuleKind>('DOMAIN-SUFFIX');
  const [quickValue, setQuickValue] = useState('');
  const [quickTargetRaw, setQuickTarget] = useState('proxy');
  const [quickGroupId, setQuickGroupId] = useState<string | null>(null);
  const [quickError, setQuickError] = useState<string | null>(null);
  const [collapsedGroups, setCollapsedGroups] = useState<Set<string>>(() => new Set());
  const [customText, setCustomText] = useState('');
  const customSeenRef = useRef('');
  const [savingCustom, setSavingCustom] = useState(false);

  // Modals: Custom Group Editor, Custom Rule Editor, Android App Picker
  const [groupModal, setGroupModal] = useState<{ open: boolean; existing: CustomRuleGroup | null }>({
    open: false,
    existing: null,
  });
  const [editingRule, setEditingRule] = useState<CustomRule | null>(null);
  const [appPickerTarget, setAppPickerTarget] = useState<'quick' | ((pkg: string) => void) | null>(null);

  // Section ② Rule-sets multi-select bulk state
  const [selectingRaw, setSelecting] = useState(false);
  const selecting = selectingRaw && providers.length > 0;
  const [selectedIds, setSelectedIds] = useState<Set<string>>(() => new Set());

  // Collapsible Advanced
  const [advancedOpen, setAdvancedOpen] = useState(false);
  useTick(30);

  const reloadCustom = useCallback(() => {
    return Promise.all([
      engine.activeRuleProfile().catch(() => null),
      engine.customRulesParsed().catch(() => [] as CustomRule[]),
      engine.customRules().catch(() => ''),
      engine.customRuleGroups().catch(() => [] as CustomRuleGroup[]),
    ]).then(([prof, parsed, raw, cgroups]) => {
      setActiveProfile(prof);
      setRules(parsed);
      setCustomGroups(cgroups);
      setQuickGroupId((prev) => (prev && cgroups.some((g) => g.id === prev) ? prev : null));
      if (customSeenRef.current !== raw) {
        customSeenRef.current = raw;
        setCustomText(raw);
      }
    });
  }, []);

  useFocusEffect(
    useCallback(() => {
      void reloadCustom();
    }, [reloadCustom]),
  );

  useEffect(() => {
    void reloadCustom();
  }, [providers, settings, storeCustomGroups, reloadCustom]);

  const customTargets = useMemo(() => {
    const extras = extraTargetGroups(groups, providers, customGroups);
    return ['proxy', 'direct', 'reject', ...extras];
  }, [groups, providers, customGroups]);

  const quickTarget = customTargets.some((x) => x.toLowerCase() === quickTargetRaw.toLowerCase())
    ? quickTargetRaw
    : 'proxy';

  const activeQuickGroup = useMemo(
    () => (quickGroupId ? customGroups.find((g) => g.id === quickGroupId) ?? null : null),
    [quickGroupId, customGroups],
  );

  const ids = providers.map((p) => p.id);
  const allOn = providers.length > 0 && providers.every((p) => p.enabled);
  const allOff = providers.length > 0 && providers.every((p) => !p.enabled);
  const anyUpdating = providers.some((p) => p.updating);
  const hasPresets = providers.some((p) => p.preset != null);

  // ------------------------------------------------------- profile actions

  const applyProfile = async (profile: RuleProfileId) => {
    if (activeProfile === profile) return;
    const { title } = profileMeta(profile);
    selectionHaptic();
    if (hasPresets) {
      const yes = await askConfirm({
        title: t('rules.profile_confirm_title', [title]),
        message: t('rules.profile_confirm_body'),
        confirmLabel: t('btn.apply_rules'),
      });
      if (!yes) return;
    }
    configureLayoutMotion();
    const ok = await attempt(engine.applyRuleProfile(profile).then(() => true));
    if (ok) {
      notify('success', t('rules.profile_applied', [title]));
      void reloadCustom();
    }
  };

  // -------------------------------------------------- custom rule actions

  const submitQuickRule = async () => {
    const raw = quickValue.trim();
    if (raw === '' || savingCustom) return;
    lightHaptic();
    setSavingCustom(true);
    try {
      const target = activeQuickGroup ? activeQuickGroup.target : quickTarget;
      const added = await engine.addStructuredCustomRuleInGroup(quickKind, raw, target, quickGroupId);
      setQuickError(null);
      if (added) {
        setQuickValue('');
        configureLayoutMotion();
        notify('success', t('rules.custom_added'));
      } else {
        notify('info', t('rules.custom_exists'));
      }
      await reloadCustom();
    } catch (e) {
      setQuickError(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingCustom(false);
    }
  };

  const pickQuickKind = async () => {
    const picked = await askChoice({
      title: t('rules.custom_type'),
      options: CUSTOM_RULE_QUICK_KINDS.map((k) => ({ value: k, label: kindLabel(k) })),
      value: quickKind,
    });
    if (picked) {
      selectionHaptic();
      setQuickKind(picked);
      setQuickError(null);
    }
  };

  const pickQuickGroup = async () => {
    const picked = await askChoice({
      title: t('rules.group_name'),
      options: [
        { value: UNGROUPED_ID, label: t('rules.ungrouped') },
        ...customGroups.map((g) => ({ value: g.id, label: g.name })),
      ],
      value: quickGroupId ?? UNGROUPED_ID,
    });
    if (picked !== undefined) {
      selectionHaptic();
      setQuickGroupId(picked === UNGROUPED_ID ? null : picked);
    }
  };

  const pickQuickTarget = async () => {
    const picked = await askChoice({
      title: t('rules.target'),
      options: customTargets.map((x) => ({ value: x, label: targetLabel(x) })),
      value: quickTarget,
    });
    if (picked) {
      selectionHaptic();
      setQuickTarget(picked);
    }
  };

  const applyCustomText = async () => {
    if (savingCustom) return;
    setSavingCustom(true);
    const ok = await attempt(engine.setCustomRules(customText).then(() => true));
    setSavingCustom(false);
    if (!ok) return;
    customSeenRef.current = customText;
    notify('success', t('rules.applied'));
    await reloadCustom();
  };

  const jumpToCustomGroup = async (g: CustomRuleGroup) => {
    const tag = (await engine.customRuleGroupTagFor(g.id).catch(() => null)) ?? g.name;
    focusProxyGroup(tag);
    router.navigate('/(tabs)/proxies');
  };

  const pickCustomGroupTarget = async (g: CustomRuleGroup) => {
    const canOwn = g.target.toLowerCase() !== 'reject' && g.target.toLowerCase() !== 'block';
    const extras = extraTargetGroups(groups, providers, customGroups).filter(
      (n) => n.toLowerCase() !== g.name.toLowerCase(),
    );
    const current = g.own_group && canOwn ? OWN_GROUP_VALUE : g.target;
    const options = [
      { value: 'proxy', label: t('target.proxy') },
      { value: 'direct', label: t('target.direct') },
      { value: 'reject', label: t('target.reject') },
      { value: OWN_GROUP_VALUE, label: t('rules.own_group_option') },
      ...extras.map((n) => ({ value: n, label: outboundLabel(n) })),
    ];
    if (!options.some((o) => o.value.toLowerCase() === current.toLowerCase())) {
      options.push({ value: current, label: targetLabel(current) });
    }
    const picked = await askChoice({ title: g.name, message: t('rules.group_target_hint'), options, value: current });
    if (picked === undefined || picked === current) return;
    selectionHaptic();
    if (picked === OWN_GROUP_VALUE) {
      const prev = canOwn ? g.target : 'proxy';
      await attempt(engine.setCustomRuleGroupTarget(g.id, prev, true));
    } else {
      await attempt(engine.setCustomRuleGroupTarget(g.id, picked, false));
    }
    await reloadCustom();
  };

  const deleteCustomGroup = async (g: CustomRuleGroup) => {
    const yes = await askConfirm({
      title: t('rules.delete_group_title'),
      message: t('rules.delete_group_body', [g.name]),
      confirmLabel: t('btn.delete'),
      destructive: true,
    });
    if (!yes) return;
    configureLayoutMotion();
    await attempt(engine.removeCustomRuleGroup(g.id));
    await reloadCustom();
  };

  const toggleCollapseGroup = (id: string) => {
    selectionHaptic();
    configureLayoutMotion();
    setCollapsedGroups((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const changeCustomRuleTarget = async (r: CustomRule) => {
    if (!r.kind) return;
    const opts = customTargets.map((x) => ({ value: x, label: targetLabel(x) }));
    if (r.target && !opts.some((o) => o.value.toLowerCase() === r.target.toLowerCase())) {
      opts.push({ value: r.target, label: targetLabel(r.target) });
    }
    const picked = await askChoice({ title: r.value, options: opts, value: r.target });
    if (!picked || picked === r.target) return;
    selectionHaptic();
    const ok = await attempt(engine.updateCustomRule(r.line_index, r.kind, r.value, picked, r.enabled).then(() => true));
    if (ok) await reloadCustom();
  };

  const moveRuleToGroup = async (r: CustomRule) => {
    const curGroup = r.group ? customGroups.find((g) => g.name.toLowerCase() === r.group?.toLowerCase()) : null;
    const picked = await askChoice({
      title: t('rules.move_to_group_mobile'),
      options: [
        { value: UNGROUPED_ID, label: t('rules.ungrouped') },
        ...customGroups.map((g) => ({ value: g.id, label: g.name })),
      ],
      value: curGroup?.id ?? UNGROUPED_ID,
    });
    if (picked === undefined) return;
    const destId = picked === UNGROUPED_ID ? null : picked;
    if (destId === (curGroup?.id ?? null)) return;
    selectionHaptic();
    configureLayoutMotion();
    const ok = await attempt(engine.moveCustomRuleToGroup(r.line_index, destId).then(() => true));
    if (!ok) return;
    const destGroup = destId ? customGroups.find((g) => g.id === destId) : null;
    notify('success', destGroup ? t('rules.moved_to_group', [destGroup.name]) : t('rules.moved_ungrouped'));
    await reloadCustom();
  };

  // ---------------------------------------------------- rule-set actions

  const jumpToProviderGroup = async (p: RuleProvider) => {
    const tag = (await engine.ruleGroupTagFor(p.id).catch(() => null)) ?? p.name;
    focusProxyGroup(tag);
    router.navigate('/(tabs)/proxies');
  };

  const pickProviderTarget = async (p: RuleProvider) => {
    const canOwn = p.target.toLowerCase() !== 'reject' && p.target.toLowerCase() !== 'block';
    const extras = extraTargetGroups(groups, providers, customGroups).filter(
      (g) => g.toLowerCase() !== p.name.toLowerCase(),
    );
    const current = p.own_group && canOwn ? OWN_GROUP_VALUE : p.target;
    const options = [
      { value: 'proxy', label: t('target.proxy') },
      { value: 'direct', label: t('target.direct') },
      { value: 'reject', label: t('target.reject') },
      { value: OWN_GROUP_VALUE, label: t('rules.own_group_option') },
      ...extras.map((g) => ({ value: g, label: outboundLabel(g) })),
    ];
    if (!options.some((o) => o.value.toLowerCase() === current.toLowerCase())) {
      options.push({ value: current, label: targetLabel(current) });
    }
    const picked = await askChoice({
      title: providerTitle(p),
      message: t('rules.target_hint'),
      options,
      value: current,
    });
    if (picked === undefined || picked === current) return;
    selectionHaptic();
    if (picked === OWN_GROUP_VALUE) {
      const prev = canOwn ? p.target : 'proxy';
      await attempt(engine.setRuleProviderTarget(p.id, prev, true));
    } else {
      await attempt(engine.setRuleProviderTarget(p.id, picked, false));
    }
  };

  const deleteProvider = async (p: RuleProvider) => {
    const yes = await askConfirm({
      title: t('rules.delete_title'),
      message: t('rules.delete_body', [providerTitle(p)]),
      confirmLabel: t('btn.delete'),
      destructive: true,
    });
    if (yes) {
      configureLayoutMotion();
      void engine.removeRuleProviders([p.id]);
    }
  };

  const providerMenu = async (p: RuleProvider) => {
    const hasOwnGroup = p.own_group && p.target !== 'reject';
    const picked = await askChoice({
      title: providerTitle(p),
      message: [
        providerSummary(p),
        p.rule_count > 0 ? t('rules.count', [p.rule_count]) : null,
        p.last_update ? t('meta.updated', [formatAgo(p.last_update)]) : t('subs.never_updated'),
      ]
        .filter(Boolean)
        .join(' · '),
      menu: true,
      options: [
        ...(hasOwnGroup && p.enabled ? [{ value: 'proxies', label: t('rules.goto_proxies') }] : []),
        { value: 'target', label: `${t('rules.target')}: ${providerTargetLabel(p)}` },
        { value: 'update', label: t('tip.update_now') },
        ...(p.editable ? [{ value: 'text', label: t('btn.edit_file') }] : []),
        { value: 'edit', label: t('btn.edit') },
        { value: 'delete', label: t('btn.delete'), destructive: true },
      ],
    });
    if (picked === 'proxies') void jumpToProviderGroup(p);
    if (picked === 'target') void pickProviderTarget(p);
    if (picked === 'update') void engine.updateRuleProviders([p.id]);
    if (picked === 'text') router.push({ pathname: '/rule-text', params: { id: p.id } });
    if (picked === 'edit') router.push({ pathname: '/edit-rule', params: { id: p.id } });
    if (picked === 'delete') void deleteProvider(p);
  };

  const toggleSelectId = (id: string) => {
    selectionHaptic();
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const chosenIds = ids.filter((id) => selectedIds.has(id));
  const allSelected = ids.length > 0 && chosenIds.length === ids.length;

  const bulkDelete = async () => {
    if (chosenIds.length === 0) return;
    const yes = await askConfirm({
      title: t('bulk.delete_title'),
      message: t('bulk.delete_body', [chosenIds.length]),
      confirmLabel: t('btn.delete'),
      destructive: true,
    });
    if (!yes) return;
    configureLayoutMotion();
    void engine.removeRuleProviders(chosenIds);
    setSelecting(false);
    setSelectedIds(new Set());
  };

  // Partition custom rules into Ungrouped vs each named CustomRuleGroup (matching PC).
  const ungroupedRules = rules.filter(
    (r) => !r.group || !customGroups.some((g) => g.name.toLowerCase() === r.group?.toLowerCase()),
  );
  const hasGroups = customGroups.length > 0;
  const finalDirect = settingOf(settings, 'final_direct', false);
  const template = (text: string) => (text === '' || text.includes('{name}') ? null : t('err.template'));
  const cardRadius = isIOS ? 20 : 18;
  const canQuickAdd = quickValue.trim() !== '' && !savingCustom;

  // --------------------------------------------------------- row builders

  const renderCustomRuleRow = (r: CustomRule, idx: number, total: number, inGroup: boolean) => {
    const mono = r.kind != null && MONO_KINDS.has(r.kind);
    const kindText = kindLabel(r.kind, r.kind_raw);
    const tint = targetTint(palette, r.target);
    return (
      <View key={r.line_index} style={{ opacity: r.enabled || r.error ? 1 : 0.52 }}>
        {idx > 0 ? (
          <View style={{ height: StyleSheet.hairlineWidth, backgroundColor: palette.separator, marginLeft: 32 }} />
        ) : null}
        <View style={{ paddingVertical: 9, paddingHorizontal: 4 }}>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
            <OrderButtons
              disableUp={idx === 0}
              disableDown={idx + 1 >= total}
              onUp={() => {
                configureLayoutMotion();
                void attempt(engine.moveCustomRule(r.line_index, -1)).then(() => reloadCustom());
              }}
              onDown={() => {
                configureLayoutMotion();
                void attempt(engine.moveCustomRule(r.line_index, 1)).then(() => reloadCustom());
              }}
            />
            <Pressable
              style={{ flex: 1, minWidth: 0 }}
              onPress={() => setEditingRule(r)}>
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                <Pill label={kindText} color={palette.secondary} bg={palette.fill} />
                <Text
                  numberOfLines={1}
                  style={{
                    flexShrink: 1,
                    fontSize: 14,
                    fontWeight: '500',
                    fontFamily: mono ? (isIOS ? 'Menlo' : 'monospace') : undefined,
                    color: r.error ? palette.bad : palette.text,
                  }}>
                  {r.error && !r.value ? r.raw : r.value}
                </Text>
              </View>
            </Pressable>

            {!inGroup && r.kind != null ? (
              <TargetPill
                label={targetLabel(r.target)}
                color={r.enabled ? tint : palette.tertiary}
                onPress={() => void changeCustomRuleTarget(r)}
              />
            ) : null}

            {hasGroups && r.kind != null ? (
              <IconBtn
                icon="group"
                label={t('rules.move_to_group_mobile')}
                onPress={() => void moveRuleToGroup(r)}
              />
            ) : null}

            <Toggle
              value={r.enabled}
              disabled={r.error != null}
              onChange={(v) => {
                selectionHaptic();
                void attempt(engine.setCustomRuleEnabled(r.line_index, v)).then(() => reloadCustom());
              }}
            />

            {tablet ? (
              <IconBtn icon="edit" label={t('btn.edit')} onPress={() => setEditingRule(r)} />
            ) : null}
            <IconBtn
              icon="delete"
              label={t('btn.delete')}
              color={palette.secondary}
              onPress={() => {
                configureLayoutMotion();
                void attempt(engine.removeCustomRule(r.line_index)).then(() => reloadCustom());
              }}
            />
          </View>
          {r.error ? (
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 5, marginLeft: 32, marginTop: 4 }}>
              <Icon name="error" size={14} color={palette.bad} />
              <Text style={{ flex: 1, fontSize: 12, color: palette.bad }}>{r.error}</Text>
            </View>
          ) : null}
        </View>
      </View>
    );
  };

  const renderCustomGroupCard = (g: CustomRuleGroup, gidx: number, gtotal: number) => {
    const members = rules.filter((r) => r.group?.toLowerCase() === g.name.toLowerCase());
    const collapsed = collapsedGroups.has(g.id);
    const ownActive = g.own_group && g.target.toLowerCase() !== 'reject' && g.target.toLowerCase() !== 'block';
    const tint = targetTint(palette, g.target, ownActive);

    return (
      <View
        key={g.id}
        style={{
          marginTop: 10,
          borderRadius: 16,
          borderCurve: 'continuous',
          borderWidth: 1,
          borderColor: palette.separator,
          backgroundColor: palette.background,
          padding: 10,
          opacity: g.enabled ? 1 : 0.56,
        }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
          <OrderButtons
            disableUp={gidx === 0}
            disableDown={gidx + 1 >= gtotal}
            onUp={() => {
              configureLayoutMotion();
              void attempt(engine.moveCustomRuleGroup(g.id, -1)).then(() => reloadCustom());
            }}
            onDown={() => {
              configureLayoutMotion();
              void attempt(engine.moveCustomRuleGroup(g.id, 1)).then(() => reloadCustom());
            }}
          />
          <Pressable
            hitSlop={6}
            onPress={() => toggleCollapseGroup(g.id)}
            style={{ flexDirection: 'row', alignItems: 'center', gap: 6, flex: 1, minWidth: 110 }}>
            <AnimatedChevron open={!collapsed} size={14} color={palette.secondary} />
            <Text numberOfLines={1} style={{ flexShrink: 1, fontSize: 15, fontWeight: '600', color: palette.text }}>
              {g.name}
            </Text>
            <Pill label={t('rules.group_count', [members.length])} color={palette.secondary} bg={palette.fill} />
          </Pressable>

          <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
            <TargetPill
              label={providerTargetLabel(g)}
              color={g.enabled ? tint : palette.tertiary}
              onPress={() => void pickCustomGroupTarget(g)}
            />
            {ownActive && g.enabled ? (
              <Pressable
                onPress={() => void jumpToCustomGroup(g)}
                hitSlop={6}
                style={{
                  paddingHorizontal: 8,
                  paddingVertical: 5,
                  borderRadius: 999,
                  backgroundColor: palette.fill,
                }}>
                <Text style={{ fontSize: 12, fontWeight: '600', color: palette.accent }}>{t('rules.goto_proxies')}</Text>
              </Pressable>
            ) : null}
            <Toggle
              value={g.enabled}
              onChange={(v) => {
                selectionHaptic();
                void attempt(engine.setCustomRuleGroupEnabled(g.id, v)).then(() => reloadCustom());
              }}
            />
            <IconBtn
              icon="edit"
              label={t('rules.rename_group')}
              onPress={() => setGroupModal({ open: true, existing: g })}
            />
            <IconBtn
              icon="delete"
              label={t('btn.delete')}
              color={palette.secondary}
              onPress={() => void deleteCustomGroup(g)}
            />
          </View>
        </View>

        {!collapsed ? (
          <View style={{ marginTop: 8 }}>
            <View style={{ height: StyleSheet.hairlineWidth, backgroundColor: palette.separator, marginBottom: 4 }} />
            {members.length === 0 ? (
              <Text style={{ fontSize: 12, color: palette.secondary, paddingVertical: 8, paddingHorizontal: 6 }}>
                {t('rules.group_drop_hint')}
              </Text>
            ) : (
              members.map((r, idx) => renderCustomRuleRow(r, idx, members.length, true))
            )}
          </View>
        ) : null}
      </View>
    );
  };

  const renderProviderRow = (p: RuleProvider, idx: number, total: number) => {
    const selected = selectedIds.has(p.id);
    const ownActive = p.own_group && p.target.toLowerCase() !== 'reject' && p.target.toLowerCase() !== 'block';
    const tint = targetTint(palette, p.target, ownActive);
    const meta = [
      providerSummary(p),
      p.rule_count > 0 ? t('rules.count', [p.rule_count]) : null,
      p.last_update ? t('meta.updated', [formatAgo(p.last_update)]) : t('subs.never_updated'),
    ]
      .filter(Boolean)
      .join('  ·  ');

    return (
      <View
        key={p.id}
        style={{
          opacity: p.enabled || selecting ? 1 : 0.55,
          backgroundColor: selected && selecting ? palette.fill : undefined,
          borderRadius: selected && selecting ? 12 : 0,
        }}>
        {idx > 0 ? (
          <View style={{ height: StyleSheet.hairlineWidth, backgroundColor: palette.separator, marginLeft: 32 }} />
        ) : null}
        <Pressable
          onPress={selecting ? () => toggleSelectId(p.id) : tablet ? undefined : () => void providerMenu(p)}
          android_ripple={selecting || !tablet ? { color: palette.fill } : undefined}
          style={{ paddingVertical: 10, paddingHorizontal: 4 }}>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8 }}>
            {selecting ? (
              <Icon
                name={selected ? 'checked' : 'unchecked'}
                size={22}
                color={selected ? palette.accent : palette.secondary}
              />
            ) : (
              <OrderButtons
                disableUp={idx === 0}
                disableDown={idx + 1 >= total}
                onUp={() => {
                  configureLayoutMotion();
                  void engine.moveRuleProvider(p.id, -1);
                }}
                onDown={() => {
                  configureLayoutMotion();
                  void engine.moveRuleProvider(p.id, 1);
                }}
              />
            )}

            <View style={{ flex: 1, minWidth: 0 }}>
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                <Text numberOfLines={1} style={{ flexShrink: 1, fontSize: 15, fontWeight: '500', color: palette.text }}>
                  {providerTitle(p)}
                </Text>
                {p.updating ? <Pill label={t('subs.updating')} color={palette.accent} bg={palette.fill} /> : null}
                {p.last_error && !p.updating ? (
                  <Pill label={t('subs.update_failed')} color={palette.bad} bg={palette.fill} />
                ) : null}
              </View>
              <Text numberOfLines={1} style={{ fontSize: 12, color: palette.secondary, marginTop: 2 }}>
                {meta}
              </Text>
            </View>

            {!selecting ? (
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
                <TargetPill
                  label={providerTargetLabel(p)}
                  color={p.enabled ? tint : palette.tertiary}
                  onPress={() => void pickProviderTarget(p)}
                />
                {ownActive && p.enabled ? (
                  <Pressable
                    onPress={() => void jumpToProviderGroup(p)}
                    hitSlop={6}
                    style={{
                      paddingHorizontal: 8,
                      paddingVertical: 5,
                      borderRadius: 999,
                      backgroundColor: palette.fill,
                    }}>
                    <Text style={{ fontSize: 12, fontWeight: '600', color: palette.accent }}>
                      {t('rules.goto_proxies')}
                    </Text>
                  </Pressable>
                ) : null}
                <Toggle
                  value={p.enabled}
                  onChange={(v) => {
                    selectionHaptic();
                    void engine.setRuleProvidersEnabled([p.id], v);
                  }}
                />
                {tablet ? (
                  <>
                    <IconBtn
                      icon="refresh"
                      label={t('tip.update_now')}
                      disabled={p.updating}
                      onPress={() => void engine.updateRuleProviders([p.id])}
                    />
                    {p.editable ? (
                      <IconBtn
                        icon="logs"
                        label={t('btn.edit_file')}
                        onPress={() => router.push({ pathname: '/rule-text', params: { id: p.id } })}
                      />
                    ) : null}
                    <IconBtn
                      icon="edit"
                      label={t('btn.edit')}
                      onPress={() => router.push({ pathname: '/edit-rule', params: { id: p.id } })}
                    />
                    <IconBtn
                      icon="delete"
                      label={t('btn.delete')}
                      color={palette.secondary}
                      onPress={() => void deleteProvider(p)}
                    />
                  </>
                ) : (
                  <IconBtn icon="more" label={t('btn.more')} onPress={() => void providerMenu(p)} />
                )}
              </View>
            ) : null}
          </View>

          {p.last_error && !p.updating ? (
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, marginLeft: 32, marginTop: 4 }}>
              <Icon name="error" size={14} color={palette.bad} />
              <Text numberOfLines={2} style={{ flex: 1, fontSize: 12, color: palette.bad }}>
                {p.last_error}
              </Text>
            </View>
          ) : null}
        </Pressable>
      </View>
    );
  };

  return (
    <Screen
      title={t('nav.rules')}
      wide
      actions={[
        {
          icon: 'search',
          label: t('btn.test_rules'),
          onPress: () => router.push('/rule-tester'),
        },
        {
          icon: 'apps',
          label: t('btn.service_library'),
          onPress: () => router.push('/service-library'),
        },
        {
          icon: 'add',
          label: t('btn.add'),
          menu: [
            { label: t('btn.service_library'), icon: 'apps', onPress: () => router.push('/service-library') },
            { label: t('btn.import_acl'), icon: 'download', onPress: () => router.push('/import-acl') },
            { label: t('btn.add_ruleset'), icon: 'add', onPress: () => router.push('/edit-rule') },
          ],
        },
      ]}>
      {/* Subtitle & PC-matching top action strip */}
      <View style={{ marginHorizontal: gutter, marginTop: isIOS ? 8 : 6 }}>
        <Text style={{ fontSize: 13, lineHeight: 18, color: palette.secondary, marginHorizontal: 4 }}>
          {t('rules.pipeline_subtitle')}
        </Text>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 10 }}>
          <ActionPill
            testID="open-rule-tester"
            icon="search"
            label={t('btn.test_rules')}
            onPress={() => router.push('/rule-tester')}
          />
          <ActionPill
            testID="service-library"
            icon="apps"
            label={t('btn.service_library')}
            onPress={() => router.push('/service-library')}
          />
          <ActionPill
            icon="download"
            label={t('btn.import_acl')}
            onPress={() => router.push('/import-acl')}
          />
          <ActionPill
            icon="add"
            label={t('btn.add_ruleset')}
            primary
            onPress={() => router.push('/edit-rule')}
          />
        </View>
      </View>

      {/* One-click setups (4-across on landscape tablet, 2×2 on phone/portrait tablet) */}
      <Card style={{ marginHorizontal: gutter, marginTop: 14 }}>
        <Text style={{ fontSize: 15, fontWeight: '600', color: palette.text }}>{t('rules.profiles_title')}</Text>
        <Text style={{ fontSize: 12, lineHeight: 17, color: palette.secondary, marginTop: 2, marginBottom: 12 }}>
          {t('rules.profiles_hint')}
        </Text>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 10 }}>
          {RULE_PROFILES.map((profile) => {
            const { title, desc } = profileMeta(profile);
            const active = activeProfile === profile;
            return (
              <Pressable
                key={profile}
                testID={`profile-${profile}`}
                accessibilityRole="button"
                accessibilityState={{ selected: active }}
                onPress={() => void applyProfile(profile)}
                android_ripple={{ color: palette.fill }}
                style={({ pressed }) => ({
                  width: wideTwoPane ? '23.5%' : '48%',
                  flexGrow: 1,
                  backgroundColor: active ? palette.fill : palette.background,
                  borderRadius: cardRadius - 4,
                  borderCurve: 'continuous',
                  paddingHorizontal: 12,
                  paddingVertical: 11,
                  borderWidth: active ? 1.5 : 1,
                  borderColor: active ? palette.accent : palette.separator,
                  opacity: isIOS && pressed ? 0.78 : 1,
                  overflow: 'hidden',
                })}>
                <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 6 }}>
                  <Text
                    numberOfLines={1}
                    style={{
                      flex: 1,
                      fontSize: 14,
                      fontWeight: '600',
                      color: active ? palette.accent : palette.text,
                    }}>
                    {title}
                  </Text>
                  {active ? (
                    <Pill label={t('rules.profile_active')} color={palette.accent} bg={palette.card} />
                  ) : null}
                </View>
                <Text numberOfLines={2} style={{ fontSize: 12, lineHeight: 16, color: palette.secondary, marginTop: 4 }}>
                  {desc}
                </Text>
              </Pressable>
            );
          })}
        </View>
      </Card>

      {/* ① Custom rules — inline visual + groups + text editor (1:1 PC RulesPage) */}
      <Card testID="custom-rules" style={{ marginHorizontal: gutter, marginTop: 14 }}>
        <View
          style={{
            flexDirection: 'row',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 10,
          }}>
          <StepBadge
            step="1"
            title={t('rules.step_custom')}
            count={rules.length}
            hint={t('rules.step_custom_badge')}
          />
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8 }}>
            <ActionPill
              testID="new-custom-group"
              icon="add"
              label={t('rules.new_group')}
              onPress={() => setGroupModal({ open: true, existing: null })}
            />
          </View>
        </View>

        <View style={{ marginTop: 12, maxWidth: tablet ? 320 : undefined }}>
          <Segmented
            labels={[t('rules.mode_visual'), t('rules.mode_text')]}
            index={customMode === 'visual' ? 0 : 1}
            onChange={(i) => {
              const next: CustomViewMode = i === 0 ? 'visual' : 'text';
              if (next === customMode) return;
              selectionHaptic();
              configureLayoutMotion();
              if (next === 'visual') void reloadCustom();
              setCustomMode(next);
            }}
          />
        </View>

        {customMode === 'text' ? (
          <View style={{ marginTop: 12 }}>
            <Text style={{ fontSize: 12, lineHeight: 17, color: palette.secondary, marginBottom: 8 }}>
              {t('rules.custom_help')}
            </Text>
            <TextInput
              testID="custom-rules-text"
              value={customText}
              onChangeText={setCustomText}
              multiline
              autoCorrect={false}
              autoCapitalize="none"
              textAlignVertical="top"
              placeholder={'DOMAIN-SUFFIX,openai.com,proxy\nGEOSITE,netflix,proxy\nIP-CIDR,192.168.0.0/16,direct'}
              placeholderTextColor={palette.tertiary}
              style={{
                minHeight: 180,
                fontSize: 13,
                lineHeight: 19,
                fontFamily: isIOS ? 'Menlo' : 'monospace',
                color: palette.text,
                backgroundColor: palette.background,
                borderWidth: 1,
                borderColor: palette.separator,
                borderRadius: 14,
                padding: 12,
              }}
            />
            <View
              style={{
                flexDirection: 'row',
                flexWrap: 'wrap',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 10,
                marginTop: 10,
              }}>
              <Text style={{ flex: 1, minWidth: 180, fontSize: 12, color: palette.secondary }}>
                {t('rules.custom_file')}
              </Text>
              <Button
                testID="apply-custom-rules"
                label={t('btn.apply_rules')}
                disabled={savingCustom}
                onPress={() => void applyCustomText()}
              />
            </View>
          </View>
        ) : (
          <View style={{ marginTop: 12 }}>
            {/* Inline Quick-Add bar */}
            <View
              style={{
                backgroundColor: palette.background,
                borderRadius: 14,
                borderWidth: 1,
                borderColor: palette.separator,
                padding: 10,
              }}>
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: 8 }}>
                <TextInput
                  testID="custom-rule-value"
                  value={quickValue}
                  onChangeText={(v) => {
                    setQuickValue(v);
                    if (quickError) setQuickError(null);
                  }}
                  placeholder={kindPlaceholder(quickKind)}
                  placeholderTextColor={palette.tertiary}
                  autoCorrect={false}
                  autoCapitalize="none"
                  returnKeyType="done"
                  onSubmitEditing={() => void submitQuickRule()}
                  style={{
                    flex: 1,
                    fontSize: 14,
                    color: palette.text,
                    backgroundColor: palette.fill,
                    borderRadius: 10,
                    paddingHorizontal: 12,
                    paddingVertical: isIOS ? 9 : 7,
                  }}
                />
                <Pressable
                  testID="custom-rule-add"
                  accessibilityRole="button"
                  accessibilityLabel={t('btn.add')}
                  disabled={!canQuickAdd}
                  onPress={() => void submitQuickRule()}
                  style={({ pressed }) => ({
                    flexDirection: 'row',
                    alignItems: 'center',
                    gap: 4,
                    paddingHorizontal: 14,
                    paddingVertical: isIOS ? 9 : 8,
                    borderRadius: 10,
                    backgroundColor: canQuickAdd ? palette.accent : palette.fill,
                    opacity: isIOS && pressed ? 0.78 : 1,
                  })}>
                  <Icon name="add" size={16} color={canQuickAdd ? palette.onAccent : palette.tertiary} />
                  <Text
                    style={{
                      fontSize: 14,
                      fontWeight: '600',
                      color: canQuickAdd ? palette.onAccent : palette.tertiary,
                    }}>
                    {t('btn.add')}
                  </Text>
                </Pressable>
              </View>

              <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 8, marginTop: 8 }}>
                <Chip icon="tune" label={kindLabel(quickKind)} onPress={() => void pickQuickKind()} />
                {perApp && (quickKind === 'PROCESS-NAME' || quickKind === 'PROCESS-PATH') ? (
                  <Chip icon="apps" label={t('rules.pick_app')} onPress={() => setAppPickerTarget('quick')} />
                ) : null}
                {hasGroups ? (
                  <Chip
                    icon="group"
                    label={activeQuickGroup ? activeQuickGroup.name : t('rules.ungrouped')}
                    onPress={() => void pickQuickGroup()}
                  />
                ) : null}
                {!activeQuickGroup ? (
                  <Chip icon="direct" label={targetLabel(quickTarget)} onPress={() => void pickQuickTarget()} />
                ) : (
                  <Pill
                    label={`→ ${providerTargetLabel(activeQuickGroup)}`}
                    color={targetTint(
                      palette,
                      activeQuickGroup.target,
                      activeQuickGroup.own_group && activeQuickGroup.target !== 'reject',
                    )}
                    bg={palette.fill}
                  />
                )}
              </View>

              {quickError ? (
                <View
                  style={{
                    flexDirection: 'row',
                    alignItems: 'center',
                    gap: 6,
                    marginTop: 8,
                    paddingHorizontal: 10,
                    paddingVertical: 6,
                    borderRadius: 8,
                    backgroundColor: palette.fill,
                  }}>
                  <Icon name="error" size={15} color={palette.bad} />
                  <Text style={{ flex: 1, fontSize: 12, color: palette.bad }}>{quickError}</Text>
                </View>
              ) : null}
            </View>

            {rules.length === 0 && !hasGroups ? (
              <View style={{ alignItems: 'center', paddingVertical: 28, paddingHorizontal: 16 }}>
                <Icon name="rules" size={34} color={palette.tertiary} />
                <Text style={{ fontSize: 15, fontWeight: '600', color: palette.text, marginTop: 8 }}>
                  {t('rules.custom_empty')}
                </Text>
                <Text
                  style={{
                    fontSize: 13,
                    lineHeight: 18,
                    color: palette.secondary,
                    marginTop: 4,
                    textAlign: 'center',
                  }}>
                  {t('rules.custom_empty_hint_mobile')}
                </Text>
              </View>
            ) : null}

            {!hasGroups && ungroupedRules.length > 0 ? (
              <View style={{ marginTop: 8 }}>
                {ungroupedRules.map((r, idx) => renderCustomRuleRow(r, idx, ungroupedRules.length, false))}
              </View>
            ) : null}

            {hasGroups ? (
              <View style={{ marginTop: 10 }}>
                {/* Ungrouped top-priority zone */}
                <View
                  style={{
                    borderRadius: 16,
                    borderCurve: 'continuous',
                    borderWidth: 1,
                    borderColor: palette.separator,
                    backgroundColor: palette.background,
                    padding: 10,
                  }}>
                  <View style={{ flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 6 }}>
                    <Text style={{ fontSize: 13, fontWeight: '600', color: palette.text }}>{t('rules.ungrouped')}</Text>
                    {ungroupedRules.length > 0 ? (
                      <Pill label={String(ungroupedRules.length)} color={palette.secondary} bg={palette.fill} />
                    ) : null}
                    <Text style={{ fontSize: 12, color: palette.secondary }}>{`· ${t('rules.ungrouped_hint')}`}</Text>
                  </View>
                  {ungroupedRules.length === 0 ? (
                    <Text style={{ fontSize: 12, color: palette.secondary, marginTop: 6 }}>
                      {t('rules.ungrouped_drop_hint')}
                    </Text>
                  ) : (
                    <View style={{ marginTop: 6 }}>
                      {ungroupedRules.map((r, idx) => renderCustomRuleRow(r, idx, ungroupedRules.length, false))}
                    </View>
                  )}
                </View>

                {customGroups.map((g, gidx) => renderCustomGroupCard(g, gidx, customGroups.length))}
              </View>
            ) : null}
          </View>
        )}
      </Card>

      {/* ② Routing rule-sets — inline toolbar + multi-select bulk bar */}
      <Card style={{ marginHorizontal: gutter, marginTop: 14 }}>
        <View
          style={{
            flexDirection: 'row',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 8,
            paddingBottom: providers.length > 0 ? 8 : 0,
          }}>
          <StepBadge
            step="2"
            title={t('rules.step_sets')}
            count={providers.length}
            hint={t('rules.step_sets_badge')}
          />

          {selecting ? (
            <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 6 }}>
              <ToolbarChip
                label={allSelected ? t('btn.none') : t('btn.all')}
                onPress={() => {
                  selectionHaptic();
                  setSelectedIds(allSelected ? new Set() : new Set(ids));
                }}
              />
              <ToolbarChip
                label={t('tip.enable')}
                disabled={chosenIds.length === 0}
                onPress={() => void engine.setRuleProvidersEnabled(chosenIds, true)}
              />
              <ToolbarChip
                label={t('tip.disable')}
                disabled={chosenIds.length === 0}
                onPress={() => void engine.setRuleProvidersEnabled(chosenIds, false)}
              />
              <ToolbarChip
                label={t('subs.update_one')}
                disabled={chosenIds.length === 0}
                onPress={() => void engine.updateRuleProviders(chosenIds)}
              />
              <ToolbarChip
                label={t('btn.delete')}
                destructive
                disabled={chosenIds.length === 0}
                onPress={() => void bulkDelete()}
              />
              <ToolbarChip
                label={t('btn.done')}
                primary
                onPress={() => {
                  setSelecting(false);
                  setSelectedIds(new Set());
                }}
              />
            </View>
          ) : providers.length > 0 ? (
            <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 6 }}>
              <ToolbarChip
                label={t('btn.enable_all')}
                disabled={allOn}
                onPress={() => void engine.setRuleProvidersEnabled(ids, true)}
              />
              <ToolbarChip
                label={t('btn.disable_all')}
                disabled={allOff}
                onPress={() => void engine.setRuleProvidersEnabled(ids, false)}
              />
              {anyUpdating ? (
                <View style={{ paddingHorizontal: 8 }}>
                  <Spinner size={14} />
                </View>
              ) : (
                <IconBtn
                  icon="refresh"
                  label={t('btn.update_all')}
                  onPress={() => void engine.updateRuleProviders(ids)}
                />
              )}
              <IconBtn
                icon="select"
                label={t('btn.select')}
                onPress={() => {
                  selectionHaptic();
                  setSelecting(true);
                }}
              />
            </View>
          ) : null}
        </View>

        {providers.length === 0 ? (
          <EmptyState
            icon="rules"
            title={t('rules.empty_title')}
            message={t('rules.empty_hint')}
            action={
              <Button
                label={t('btn.service_library')}
                onPress={() => router.push('/service-library')}
              />
            }
          />
        ) : (
          <View>{providers.map((p, idx) => renderProviderRow(p, idx, providers.length))}</View>
        )}
      </Card>

      {/* ③ Default fallback + Collapsible Advanced (side by side on wide tablets!) */}
      <View
        style={
          wideTwoPane
            ? { flexDirection: 'row', alignItems: 'flex-start', gap: 14, marginHorizontal: gutter, marginTop: 14 }
            : undefined
        }>
        <Card style={wideTwoPane ? { flex: 1, paddingHorizontal: 0, paddingVertical: 12 } : { marginHorizontal: gutter, marginTop: 14, paddingHorizontal: 0, paddingVertical: 12 }}>
          <View style={{ paddingHorizontal: 16, paddingBottom: 6 }}>
            <StepBadge
              step="3"
              title={t('rules.step_fallback')}
              count={0}
              hint={t('rules.step_fallback_badge')}
            />
          </View>
          <SwitchRow
            testID="rule-bypass-cn"
            title={t('rules.bypass_cn')}
            subtitle={t('rules.bypass_cn_desc')}
            value={settingOf(settings, 'bypass_cn', true)}
            onChange={(v) => {
              selectionHaptic();
              updateSettings({ bypass_cn: v });
            }}
          />
          <SwitchRow
            testID="rule-block-ads"
            title={t('rules.block_ads')}
            subtitle={t('rules.block_ads_desc')}
            value={settingOf(settings, 'block_ads', false)}
            onChange={(v) => {
              selectionHaptic();
              updateSettings({ block_ads: v });
            }}
          />
          <ChoiceRow
            testID="rule-final-outbound"
            title={t('rules.final_outbound')}
            subtitle={t('rules.final_outbound_desc')}
            message={t('rules.final_outbound_desc')}
            value={finalDirect ? 'direct' : 'proxy'}
            options={[
              { value: 'proxy', label: t('target.proxy') },
              { value: 'direct', label: t('target.direct') },
            ]}
            onChange={(v) => {
              selectionHaptic();
              updateSettings({ final_direct: v === 'direct' });
            }}
          />
        </Card>

        <Card style={wideTwoPane ? { flex: 1, paddingHorizontal: 0, paddingVertical: 8 } : { marginHorizontal: gutter, marginTop: 14, paddingHorizontal: 0, paddingVertical: 8 }}>
          <Row
            title={t('rules.advanced')}
            subtitle={t('rules.advanced_desc')}
            onPress={() => {
              configureLayoutMotion();
              setAdvancedOpen((v) => !v);
            }}
            trailing={
              <AnimatedChevron open={advancedOpen} icon="expand" degrees={180} size={16} color={palette.secondary} />
            }
          />
          {advancedOpen ? (
            <>
              <SwitchRow
                title={t('rules.via_proxy')}
                subtitle={t('rules.via_proxy_desc')}
                value={settingOf(settings, 'ruleset_via_proxy', true)}
                onChange={(v) => updateSettings({ ruleset_via_proxy: v })}
              />
              <TextRow
                title={t('rules.geosite_url')}
                description={t('rules.template_desc')}
                value={settingOf(settings, 'geosite_url', '')}
                keyboardType="url"
                validate={template}
                onChange={(v) => updateSettings({ geosite_url: v })}
              />
              <TextRow
                title={t('rules.geoip_url')}
                description={t('rules.template_desc')}
                value={settingOf(settings, 'geoip_url', '')}
                keyboardType="url"
                validate={template}
                onChange={(v) => updateSettings({ geoip_url: v })}
              />
            </>
          ) : null}
        </Card>
      </View>

      {/* PC-identical Custom Group Editor Modal */}
      {groupModal.open ? (
        <CustomGroupEditorModal
          existing={groupModal.existing}
          onClose={() => setGroupModal({ open: false, existing: null })}
          onSaved={async () => {
            configureLayoutMotion();
            setGroupModal({ open: false, existing: null });
            await reloadCustom();
          }}
        />
      ) : null}

      {/* PC-identical Custom Rule Editor Modal (all 13 kinds + validation) */}
      {editingRule ? (
        <CustomRuleEditorModal
          rule={editingRule}
          targets={customTargets}
          perApp={perApp}
          onPickApp={(cb) => setAppPickerTarget(() => cb)}
          onClose={() => setEditingRule(null)}
          onSaved={async () => {
            setEditingRule(null);
            await reloadCustom();
          }}
        />
      ) : null}

      {/* Android Installed App Picker for PROCESS-NAME rules */}
      {appPickerTarget != null ? (
        <AppPickerModal
          onSelect={(pkg) => {
            if (appPickerTarget === 'quick') {
              setQuickValue(pkg);
              setQuickError(null);
            } else {
              appPickerTarget(pkg);
            }
            setAppPickerTarget(null);
          }}
          onClose={() => setAppPickerTarget(null)}
        />
      ) : null}
    </Screen>
  );
}

// ------------------------------------------------------------ small pieces

function StepBadge({ step, title, count, hint }: { step: string; title: string; count: number; hint: string }) {
  const palette = usePalette();
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 7, flexShrink: 1 }}>
      <View
        style={{
          width: 22,
          height: 22,
          borderRadius: 11,
          backgroundColor: palette.fill,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        <Text style={{ fontSize: 12, fontWeight: '700', color: palette.accent }}>{step}</Text>
      </View>
      <Text style={{ fontSize: 15, fontWeight: '600', color: palette.text }}>{title}</Text>
      {count > 0 ? <Pill label={String(count)} color={palette.secondary} bg={palette.fill} /> : null}
      <Text style={{ fontSize: 12, color: palette.secondary }}>{`· ${hint}`}</Text>
    </View>
  );
}

function Pill({ label, color, bg }: { label: string; color: string; bg: string }) {
  return (
    <View style={{ paddingHorizontal: 8, paddingVertical: 3, borderRadius: 999, backgroundColor: bg }}>
      <Text style={{ fontSize: 11, fontWeight: '600', color }}>{label}</Text>
    </View>
  );
}

function TargetPill({ label, color, onPress }: { label: string; color: string; onPress: () => void }) {
  const palette = usePalette();
  return (
    <Pressable
      accessibilityRole="button"
      hitSlop={6}
      onPress={onPress}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: 3,
        paddingHorizontal: 10,
        paddingVertical: 5,
        borderRadius: 999,
        backgroundColor: palette.fill,
      }}>
      <Text numberOfLines={1} style={{ fontSize: 12, fontWeight: '600', color, maxWidth: 130 }}>
        {label}
      </Text>
      <Icon name="expand" size={11} color={palette.secondary} />
    </Pressable>
  );
}

function OrderButtons({
  disableUp,
  disableDown,
  onUp,
  onDown,
}: {
  disableUp: boolean;
  disableDown: boolean;
  onUp: () => void;
  onDown: () => void;
}) {
  const palette = usePalette();
  return (
    <View style={{ alignItems: 'center', justifyContent: 'center', width: 24 }}>
      <Pressable hitSlop={4} disabled={disableUp} onPress={onUp} style={{ opacity: disableUp ? 0.25 : 0.85, padding: 1 }}>
        <Icon name="chevronUp" size={15} color={palette.secondary} />
      </Pressable>
      <Pressable
        hitSlop={4}
        disabled={disableDown}
        onPress={onDown}
        style={{ opacity: disableDown ? 0.25 : 0.85, padding: 1 }}>
        <Icon name="expand" size={15} color={palette.secondary} />
      </Pressable>
    </View>
  );
}

function IconBtn({
  icon,
  label,
  color,
  disabled,
  onPress,
}: {
  icon: IconName;
  label: string;
  color?: string;
  disabled?: boolean;
  onPress: () => void;
}) {
  const palette = usePalette();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      disabled={disabled}
      hitSlop={6}
      onPress={onPress}
      style={({ pressed }) => ({
        padding: 5,
        borderRadius: 8,
        opacity: disabled ? 0.3 : pressed ? 0.6 : 1,
      })}>
      <Icon name={icon} size={18} color={color ?? palette.secondary} />
    </Pressable>
  );
}

function ActionPill({
  icon,
  label,
  primary,
  testID,
  onPress,
}: {
  icon: IconName;
  label: string;
  primary?: boolean;
  testID?: string;
  onPress: () => void;
}) {
  const palette = usePalette();
  return (
    <Pressable
      testID={testID}
      accessibilityRole="button"
      onPress={onPress}
      android_ripple={{ color: palette.fill }}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: 6,
        paddingHorizontal: 12,
        height: 34,
        borderRadius: 17,
        backgroundColor: primary ? palette.accent : palette.card,
        borderWidth: primary ? 0 : 1,
        borderColor: palette.separator,
        opacity: isIOS && pressed ? 0.72 : 1,
        overflow: 'hidden',
      })}>
      <Icon name={icon} size={15} color={primary ? palette.onAccent : palette.accent} />
      <Text style={{ fontSize: 13, fontWeight: '600', color: primary ? palette.onAccent : palette.text }}>{label}</Text>
    </Pressable>
  );
}

function ToolbarChip({
  label,
  disabled,
  destructive,
  primary,
  onPress,
}: {
  label: string;
  disabled?: boolean;
  destructive?: boolean;
  primary?: boolean;
  onPress: () => void;
}) {
  const palette = usePalette();
  return (
    <Pressable
      accessibilityRole="button"
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => ({
        paddingHorizontal: 10,
        paddingVertical: 5,
        borderRadius: 999,
        backgroundColor: primary ? palette.accent : palette.fill,
        opacity: disabled ? 0.35 : pressed ? 0.7 : 1,
      })}>
      <Text
        style={{
          fontSize: 12,
          fontWeight: '600',
          color: primary ? palette.onAccent : destructive ? palette.bad : palette.text,
        }}>
        {label}
      </Text>
    </Pressable>
  );
}

// ------------------------------------------------------------- modal forms

function CustomGroupEditorModal({
  existing,
  onClose,
  onSaved,
}: {
  existing: CustomRuleGroup | null;
  onClose: () => void;
  onSaved: () => Promise<void>;
}) {
  const t = useT();
  const palette = usePalette();
  const renaming = existing != null;
  const [name, setName] = useState(existing?.name ?? '');
  const [targetChoice, setTargetChoice] = useState<string>(OWN_GROUP_VALUE);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const targetChoices = [
    { value: OWN_GROUP_VALUE, label: t('rules.own_group_option') },
    { value: 'proxy', label: t('target.proxy') },
    { value: 'direct', label: t('target.direct') },
    { value: 'reject', label: t('target.reject') },
  ];

  const save = async () => {
    const trimmed = name.trim();
    if (trimmed === '') {
      setError(t('err.empty'));
      return;
    }
    setSaving(true);
    try {
      if (existing) {
        await engine.renameCustomRuleGroup(existing.id, trimmed);
      } else {
        const isOwn = targetChoice === OWN_GROUP_VALUE;
        await engine.createCustomRuleGroup(trimmed, isOwn ? 'proxy' : targetChoice, isOwn);
      }
      await onSaved();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal visible transparent animationType="fade" onRequestClose={onClose}>
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={{
          flex: 1,
          backgroundColor: 'rgba(0,0,0,0.45)',
          justifyContent: 'center',
          alignItems: 'center',
          padding: 20,
        }}>
        <View
          style={{
            width: '100%',
            maxWidth: 460,
            backgroundColor: palette.card,
            borderRadius: 24,
            borderCurve: 'continuous',
            padding: 20,
          }}>
          <Text style={{ fontSize: 18, fontWeight: '600', color: palette.text }}>
            {renaming ? t('rules.rename_group') : t('rules.new_group')}
          </Text>

          <Text style={{ fontSize: 13, fontWeight: '500', color: palette.secondary, marginTop: 14 }}>
            {t('rules.group_name')}
          </Text>
          <TextInput
            value={name}
            onChangeText={(v) => {
              setName(v);
              setError(null);
            }}
            placeholder={t('rules.group_name_placeholder')}
            placeholderTextColor={palette.tertiary}
            autoFocus
            onSubmitEditing={() => void save()}
            style={{
              marginTop: 6,
              fontSize: 15,
              color: palette.text,
              backgroundColor: palette.fill,
              borderRadius: 12,
              paddingHorizontal: 12,
              paddingVertical: 10,
            }}
          />
          <Text style={{ fontSize: 12, lineHeight: 16, color: palette.secondary, marginTop: 6 }}>
            {t('rules.group_name_hint')}
          </Text>

          {!renaming ? (
            <>
              <Text style={{ fontSize: 13, fontWeight: '500', color: palette.secondary, marginTop: 14 }}>
                {t('rules.group_target')}
              </Text>
              <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 8 }}>
                {targetChoices.map((opt) => {
                  const active = targetChoice === opt.value;
                  return (
                    <Pressable
                      key={opt.value}
                      onPress={() => {
                        selectionHaptic();
                        setTargetChoice(opt.value);
                      }}
                      style={{
                        paddingHorizontal: 12,
                        paddingVertical: 7,
                        borderRadius: 999,
                        borderWidth: active ? 1.5 : 1,
                        borderColor: active ? palette.accent : palette.separator,
                        backgroundColor: active ? palette.fill : 'transparent',
                      }}>
                      <Text
                        style={{
                          fontSize: 13,
                          fontWeight: active ? '600' : '400',
                          color: active ? palette.accent : palette.text,
                        }}>
                        {opt.label}
                      </Text>
                    </Pressable>
                  );
                })}
              </View>
              <Text style={{ fontSize: 12, lineHeight: 16, color: palette.secondary, marginTop: 6 }}>
                {t('rules.group_target_hint')}
              </Text>
            </>
          ) : null}

          {error ? (
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 12 }}>
              <Icon name="error" size={16} color={palette.bad} />
              <Text style={{ flex: 1, fontSize: 13, color: palette.bad }}>{error}</Text>
            </View>
          ) : null}

          <View style={{ flexDirection: 'row', justifyContent: 'flex-end', gap: 10, marginTop: 20 }}>
            <Button tinted label={t('btn.cancel')} onPress={onClose} />
            <Button
              label={renaming ? t('btn.save') : t('btn.add')}
              disabled={saving}
              onPress={() => void save()}
            />
          </View>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

function CustomRuleEditorModal({
  rule,
  targets,
  perApp,
  onPickApp,
  onClose,
  onSaved,
}: {
  rule: CustomRule;
  targets: string[];
  perApp: boolean;
  onPickApp: (cb: (pkg: string) => void) => void;
  onClose: () => void;
  onSaved: () => Promise<void>;
}) {
  const t = useT();
  const palette = usePalette();
  const [kind, setKind] = useState<CustomRuleKind>(rule.kind ?? 'DOMAIN-SUFFIX');
  const [value, setValue] = useState(rule.value);
  const [target, setTarget] = useState(rule.target || 'proxy');
  const [error, setError] = useState<string | null>(rule.error);
  const [saving, setSaving] = useState(false);

  const allTargets = useMemo(() => {
    const list = [...targets];
    if (target && !list.some((x) => x.toLowerCase() === target.toLowerCase())) {
      list.push(target);
    }
    return list;
  }, [targets, target]);

  const pickKind = async () => {
    const picked = await askChoice({
      title: t('rules.custom_type'),
      options: CUSTOM_RULE_KINDS.map((k) => ({ value: k, label: kindLabel(k) })),
      value: kind,
    });
    if (picked) {
      setKind(picked);
      setError(null);
    }
  };

  const pickTarget = async () => {
    const picked = await askChoice({
      title: t('rules.target'),
      options: allTargets.map((x) => ({ value: x, label: targetLabel(x) })),
      value: target,
    });
    if (picked) setTarget(picked);
  };

  const save = async () => {
    setSaving(true);
    try {
      await engine.updateCustomRule(rule.line_index, kind, value, target, rule.enabled);
      await onSaved();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal visible transparent animationType="fade" onRequestClose={onClose}>
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={{
          flex: 1,
          backgroundColor: 'rgba(0,0,0,0.45)',
          justifyContent: 'center',
          alignItems: 'center',
          padding: 20,
        }}>
        <View
          style={{
            width: '100%',
            maxWidth: 480,
            backgroundColor: palette.card,
            borderRadius: 24,
            borderCurve: 'continuous',
            padding: 20,
          }}>
          <Text style={{ fontSize: 18, fontWeight: '600', color: palette.text }}>{t('rules.edit_custom_title')}</Text>

          <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 14 }}>
            <Chip icon="tune" label={kindLabel(kind)} onPress={() => void pickKind()} />
            {!rule.group ? (
              <Chip icon="direct" label={targetLabel(target)} onPress={() => void pickTarget()} />
            ) : null}
            {perApp && (kind === 'PROCESS-NAME' || kind === 'PROCESS-PATH') ? (
              <Chip
                icon="apps"
                label={t('rules.pick_app')}
                onPress={() =>
                  onPickApp((pkg) => {
                    setValue(pkg);
                    setError(null);
                  })
                }
              />
            ) : null}
          </View>

          <Text style={{ fontSize: 13, fontWeight: '500', color: palette.secondary, marginTop: 14 }}>
            {t('rules.custom_value')}
          </Text>
          <TextInput
            value={value}
            onChangeText={(v) => {
              setValue(v);
              setError(null);
            }}
            placeholder={kindPlaceholder(kind)}
            placeholderTextColor={palette.tertiary}
            autoCorrect={false}
            autoCapitalize="none"
            autoFocus
            onSubmitEditing={() => void save()}
            style={{
              marginTop: 6,
              fontSize: 15,
              color: palette.text,
              backgroundColor: palette.fill,
              borderRadius: 12,
              paddingHorizontal: 12,
              paddingVertical: 10,
            }}
          />

          {error ? (
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 12 }}>
              <Icon name="error" size={16} color={palette.bad} />
              <Text style={{ flex: 1, fontSize: 13, color: palette.bad }}>{error}</Text>
            </View>
          ) : null}

          <View style={{ flexDirection: 'row', justifyContent: 'flex-end', gap: 10, marginTop: 20 }}>
            <Button tinted label={t('btn.cancel')} onPress={onClose} />
            <Button label={t('btn.save')} disabled={saving} onPress={() => void save()} />
          </View>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

function AppPickerModal({ onSelect, onClose }: { onSelect: (pkg: string) => void; onClose: () => void }) {
  const t = useT();
  const palette = usePalette();
  const [apps, setApps] = useState<{ package: string; label: string }[] | null>(null);
  const [filter, setFilter] = useState('');

  useEffect(() => {
    void Native.apps().then(setApps, () => setApps([]));
  }, []);

  const f = filter.toLowerCase();
  const shown = (apps ?? []).filter((a) => f === '' || a.label.toLowerCase().includes(f) || a.package.includes(f));

  return (
    <Modal visible transparent animationType="fade" onRequestClose={onClose}>
      <View
        style={{
          flex: 1,
          backgroundColor: 'rgba(0,0,0,0.45)',
          justifyContent: 'center',
          alignItems: 'center',
          padding: 20,
        }}>
        <View
          style={{
            width: '100%',
            maxWidth: 480,
            maxHeight: '80%',
            backgroundColor: palette.card,
            borderRadius: 24,
            borderCurve: 'continuous',
            padding: 18,
          }}>
          <Text style={{ fontSize: 18, fontWeight: '600', color: palette.text }}>{t('rules.pick_app')}</Text>
          <TextInput
            value={filter}
            onChangeText={setFilter}
            placeholder={t('perapp.search')}
            placeholderTextColor={palette.tertiary}
            autoCorrect={false}
            autoCapitalize="none"
            style={{
              marginTop: 10,
              marginBottom: 8,
              fontSize: 14,
              color: palette.text,
              backgroundColor: palette.fill,
              borderRadius: 12,
              paddingHorizontal: 12,
              paddingVertical: 9,
            }}
          />
          {apps == null ? (
            <View style={{ paddingVertical: 32, alignItems: 'center' }}>
              <Spinner />
            </View>
          ) : (
            <FlatList
              data={shown}
              keyExtractor={(a) => a.package}
              keyboardShouldPersistTaps="handled"
              style={{ maxHeight: 360 }}
              renderItem={({ item }) => (
                <Pressable
                  onPress={() => onSelect(item.package)}
                  android_ripple={{ color: palette.fill }}
                  style={{ paddingVertical: 9, paddingHorizontal: 6 }}>
                  <Text numberOfLines={1} style={{ fontSize: 15, fontWeight: '500', color: palette.text }}>
                    {item.label}
                  </Text>
                  <Text numberOfLines={1} style={{ fontSize: 12, color: palette.secondary, marginTop: 1 }}>
                    {item.package}
                  </Text>
                </Pressable>
              )}
            />
          )}
          <View style={{ flexDirection: 'row', justifyContent: 'flex-end', marginTop: 12 }}>
            <Button tinted label={t('btn.close')} onPress={onClose} />
          </View>
        </View>
      </View>
    </Modal>
  );
}
