/* Shared alert helpers (used by the doctor alert queue, the doctor patient
   view, and the patient dashboard critical notice). */

// Localize an alert via alertRule.<rule_code> with trigger_data as interpolation
// params. Falls back to alerts.message for legacy / broadcast rows (rule_code
// = NULL) and to alertRule.unknown_rule for unknown codes.
export function localizeAlert(a, t) {
  if (a.rule_code) {
    const key = `alertRule.${a.rule_code}`;
    const text = t(key, a.trigger_data || {});
    if (text !== key) return text;
    return t('alertRule.unknown_rule', { rule_code: a.rule_code });
  }
  return a.message || t('alertRule.unknown_rule', { rule_code: '—' });
}

export const isCriticalSeverity = (s) => s === 'emergency' || s === 'critical';
