import * as DocumentPicker from 'expo-document-picker';
import { Directory, File } from 'expo-file-system';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useState } from 'react';

import { RULE_FORMATS, type RuleFormat, type RuleProvider, blankRuleProvider, engine } from '@/core/engine';
import { outboundLabel } from '@/core/format';
import { useT } from '@/core/hooks';
import { extraTargetGroups } from '@/core/rules-ui';
import { attempt, notify, useStore } from '@/core/store';
import { ChoiceRow, Field, Row, Screen, Section, SwitchRow, useClose } from '@/ui/kit';
import { isIOS } from '@/ui/theme';

const isUrl = (text: string) => /^https?:\/\/\S+$/.test(text);

/** Adds or edits a rule-set (`id` edits), matching desktop `RuleEditor`. */
export default function EditRule() {
  const t = useT();
  const router = useRouter();
  const close = useClose();
  const { id } = useLocalSearchParams<{ id?: string }>();
  const existing = useStore((s) => s.ruleProviders.find((p) => p.id === id));
  const providers = useStore((s) => s.ruleProviders);
  const groups = useStore((s) => s.groups);
  const customGroups = useStore((s) => s.customRuleGroups);
  const dataDir = useStore((s) => s.host?.dataDir ?? '');
  const isNew = !existing;

  const [rule, setRule] = useState<RuleProvider>(() => existing ?? blankRuleProvider());
  const [hours, setHours] = useState(String(rule.interval_hours));
  const [checked, setChecked] = useState(false);
  const [saving, setSaving] = useState(false);
  const patch = (changes: Partial<RuleProvider>) => setRule((r) => ({ ...r, ...changes }));

  const source = rule.source.trim().replace(/^"+|"+$/g, '');
  const trimmedHours = hours.trim();
  const errors = {
    source: isUrl(source) || source.startsWith('/') ? null : t('rules.err_source'),
    interval: trimmedHours === '' || /^\d+$/.test(trimmedHours) ? null : t('editor.err_interval'),
  };
  const shown = (e: string | null) => (checked ? e : null);

  /** A rule-set file from the device: copied into the app's data, where the core can read it. */
  const chooseFile = async () => {
    const picked = await DocumentPicker.getDocumentAsync({ copyToCacheDirectory: true });
    const asset = picked.assets?.[0];
    if (!asset) return;
    try {
      const folder = new Directory(`file://${dataDir}`, 'imported');
      if (!folder.exists) folder.create({ intermediates: true });
      const target = new File(folder, asset.name);
      if (target.exists) target.delete();
      new File(asset.uri).copy(target);
      patch({
        source: `${dataDir}/imported/${asset.name}`,
        name: rule.name.trim() === '' ? asset.name.replace(/\.[^.]+$/, '') : rule.name,
      });
    } catch (e) {
      notify('error', String(e));
    }
  };

  const canGroup = !['reject', 'block'].includes(rule.target.toLowerCase());

  const save = async () => {
    setChecked(true);
    if (Object.values(errors).some(Boolean)) return;
    setSaving(true);
    const derivedName =
      rule.name.trim() ||
      source
        .split(/[\\/]/)
        .pop()
        ?.split(/[.?]/)[0] ||
      'rule-set';
    const next: RuleProvider = {
      ...rule,
      source,
      name: derivedName,
      interval_hours: trimmedHours === '' ? 24 : Number(trimmedHours),
      own_group: rule.own_group && canGroup,
    };
    const saved = await attempt(engine.saveRuleProvider(next));
    setSaving(false);
    if (saved !== undefined) close();
  };

  const extraGroups = extraTargetGroups(groups, providers, customGroups).filter(
    (g) => g.toLowerCase() !== rule.name.toLowerCase(),
  );
  const targetOptions = [
    { value: 'proxy', label: t('target.proxy') },
    { value: 'direct', label: t('target.direct') },
    { value: 'reject', label: t('target.reject') },
    ...extraGroups.map((g) => ({ value: g, label: outboundLabel(g) })),
  ];
  if (!targetOptions.some((o) => o.value.toLowerCase() === rule.target.toLowerCase())) {
    targetOptions.push({ value: rule.target, label: outboundLabel(rule.target) });
  }

  return (
    <Screen
      title={isNew ? t('btn.add_ruleset') : t('rules.edit_title')}
      modal
      actions={[
        {
          icon: 'check',
          label: isNew ? t('btn.add') : t('btn.save'),
          text: isNew ? t('btn.add') : t('btn.save'),
          primary: true,
          disabled: saving,
          onPress: () => void save(),
        },
      ]}>
      <Section header={t('rules.source')} footer={t('rules.source_hint')}>
        <Field
          label={t('editor.name')}
          value={rule.name}
          onChange={(name) => patch({ name })}
          placeholder="Google"
        />
        <Field
          testID="rule-source"
          label={t('rules.source')}
          value={rule.source}
          onChange={(v) => patch({ source: v })}
          placeholder="https://…/Google.list"
          keyboardType="url"
          autoFocus={isNew}
          error={shown(errors.source)}
        />
        <Row
          title={t('btn.browse')}
          icon={{ name: 'folder', color: isIOS ? '#007AFF' : undefined }}
          onPress={() => void chooseFile()}
        />
      </Section>

      <Section footer={t('rules.target_hint')}>
        <ChoiceRow
          title={t('rules.format')}
          value={rule.format}
          options={(Object.keys(RULE_FORMATS) as RuleFormat[]).map((f) => ({
            value: f,
            label: f === 'auto' ? t('rules.format_auto') : RULE_FORMATS[f],
          }))}
          onChange={(format) => patch({ format })}
        />
        <ChoiceRow
          title={t('rules.target')}
          message={t('rules.target_hint')}
          value={rule.target}
          options={targetOptions}
          onChange={(target) => patch({ target })}
        />
        {canGroup ? (
          <SwitchRow
            title={t('rules.own_group')}
            subtitle={t('rules.own_group_desc_mobile')}
            value={rule.own_group}
            onChange={(own_group) => patch({ own_group })}
          />
        ) : null}
      </Section>

      <Section>
        <Field
          label={t('editor.interval')}
          value={hours}
          onChange={setHours}
          placeholder="24"
          keyboardType="number-pad"
          helper={t('editor.interval_hint')}
          error={shown(errors.interval)}
        />
      </Section>

      {existing && existing.editable ? (
        <Section>
          <Row
            title={t('btn.edit_file')}
            icon={{ name: 'logs', color: isIOS ? '#8E8E93' : undefined }}
            chevron
            onPress={() => router.push({ pathname: '/rule-text', params: { id: existing.id } })}
          />
        </Section>
      ) : null}
    </Screen>
  );
}
