import { useEffect, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { Card, Button, Input, Select, Avatar, PageHead } from '../components/UI';
import { supabase } from '../lib/supabase';
import { useAuth } from '../context/AuthContext';
import { useI18n } from '../i18n';

export default function Profile() {
  const { profile, refreshProfile, profileError, loading: authLoading, user } = useAuth();
  const { t, setLang } = useI18n();
  const [userForm, setUserForm] = useState({ full_name: '', phone: '', language: 'en' });
  const [patientForm, setPatientForm] = useState({
    age: '', gender: '', height: '', weight: '', diagnosis: '', cardiac_event: '',
    emergency_contact_name: '', emergency_contact_phone: '',
  });
  const [doctorForm, setDoctorForm] = useState({ hospital_name: '', specialization: 'Cardiology', license_number: '' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');
  const [error, setError] = useState('');

  useEffect(() => {
    if (!profile) return;
    setUserForm({
      full_name: profile.full_name || '',
      phone: profile.phone || '',
      language: profile.language || 'en',
    });
    const p = profile.patients?.[0];
    if (p) {
      setPatientForm({
        age: p.age ?? '',
        gender: p.gender || '',
        height: p.height ?? '',
        weight: p.weight ?? '',
        diagnosis: p.diagnosis || '',
        cardiac_event: p.cardiac_event || '',
        emergency_contact_name: p.emergency_contact_name || '',
        emergency_contact_phone: p.emergency_contact_phone || '',
      });
    }
    const d = profile.doctors?.[0];
    if (d) {
      setDoctorForm({
        hospital_name: d.hospital_name || '',
        specialization: d.specialization || 'Cardiology',
        license_number: d.license_number || '',
      });
    }
  }, [profile]);

  if (!profile) {
    if (authLoading) {
      return <div style={{ padding: 40, color: 'var(--text-muted)' }}>{t('profile.loading')}</div>;
    }
    return (
      <div style={{ padding: 40 }}>
        <h1 style={{ fontSize: 22, fontWeight: 700, marginBottom: 12 }}>{t('profile.unavailable')}</h1>
        <p style={{ fontSize: 14, color: 'var(--text-secondary)', marginBottom: 16, maxWidth: 560 }}>
          {t('profile.unavailableBody')}
        </p>
        {profileError && (
          <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '12px 14px', marginBottom: 16, maxWidth: 560 }}>
            <span style={{ fontSize: 13, color: 'var(--danger)' }}>{profileError}</span>
          </div>
        )}
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 16 }}>
          {t('profile.signedInAs', { email: user?.email || '—', id: user?.id?.slice(0, 8) || '' })}
        </div>
        <Button onClick={refreshProfile}>{t('profile.retry')}</Button>
      </div>
    );
  }

  const isPatient = profile.role === 'patient';
  const isDoctor = profile.role === 'doctor';
  const userId = profile.id;

  const handleSave = async () => {
    setSaving(true);
    setError('');
    setMsg('');
    try {
      const { error: uErr } = await supabase
        .from('users')
        .update({
          full_name: userForm.full_name,
          phone: userForm.phone || null,
          language: userForm.language,
          updated_at: new Date().toISOString(),
        })
        .eq('id', userId);
      if (uErr) throw uErr;

      // Apply preferred language to the i18n provider so the UI flips immediately.
      setLang(userForm.language === 'bn' ? 'bn' : 'en');

      if (isPatient) {
        const payload = {
          age: patientForm.age ? parseInt(patientForm.age, 10) : null,
          gender: patientForm.gender || null,
          height: patientForm.height ? parseFloat(patientForm.height) : null,
          weight: patientForm.weight ? parseFloat(patientForm.weight) : null,
          diagnosis: patientForm.diagnosis || null,
          cardiac_event: patientForm.cardiac_event || null,
          emergency_contact_name: patientForm.emergency_contact_name || null,
          emergency_contact_phone: patientForm.emergency_contact_phone || null,
        };
        const { error: pErr } = await supabase.from('patients').update(payload).eq('user_id', userId);
        if (pErr) throw pErr;
      } else if (isDoctor) {
        const payload = {
          hospital_name: doctorForm.hospital_name || null,
          specialization: doctorForm.specialization || null,
          license_number: doctorForm.license_number || null,
        };
        const { error: dErr } = await supabase.from('doctors').update(payload).eq('user_id', userId);
        if (dErr) throw dErr;
      }

      await refreshProfile();
      setMsg(t('profile.profileUpdated'));
    } catch (err) {
      setError(humaneError(err, t('profile.cannotSave')));
    } finally {
      setSaving(false);
    }
  };

  const roleLabel = isDoctor ? t('profile.doctorRole') : t('profile.patientRole');

  return (
    <div>
      <PageHead title={t('profile.title')} />

      <Card style={{ marginBottom: 24 }}>
        <div style={{ display: 'flex', gap: 20, alignItems: 'center', marginBottom: 24 }}>
          <Avatar name={userForm.full_name || profile.email} size={64} />
          <div>
            <div style={{ fontSize: 18, fontWeight: 700 }}>{userForm.full_name || '—'}</div>
            <div style={{ fontSize: 13, color: 'var(--text-secondary)' }}>{profile.email}</div>
            <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 2 }}>
              {t('profile.idLine', { role: roleLabel, id: userId })}
            </div>
          </div>
        </div>

        {error && (
          <div style={{ background: 'var(--danger-light)', borderRadius: 10, padding: '10px 14px', marginBottom: 12, fontSize: 13, color: 'var(--danger)' }}>{error}</div>
        )}
        {msg && (
          <div style={{ background: 'var(--teal-light)', borderRadius: 10, padding: '10px 14px', marginBottom: 12, fontSize: 13, color: 'var(--accent-ink)' }}>{msg}</div>
        )}

        <h2 style={{ fontSize: 16, fontWeight: 700, marginBottom: 12 }}>{t('profile.account')}</h2>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 14, marginBottom: 24 }}>
          <Input label={t('profile.fullName')} value={userForm.full_name} onChange={e => setUserForm({ ...userForm, full_name: e.target.value })} />
          <Input label={t('profile.phone')} value={userForm.phone} onChange={e => setUserForm({ ...userForm, phone: e.target.value })} placeholder={t('profile.phonePlaceholder')} />
          <Select
            label={t('profile.language')}
            value={userForm.language}
            onChange={e => setUserForm({ ...userForm, language: e.target.value })}
            options={[{ value: 'en', label: t('profile.languageEnglish') }, { value: 'bn', label: t('profile.languageBangla') }]}
          />
        </div>

        {isPatient && (
          <>
            <h2 style={{ fontSize: 16, fontWeight: 700, marginBottom: 12 }}>{t('profile.healthInfo')}</h2>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 14, marginBottom: 24 }}>
              <Input label={t('profile.age')} type="number" value={patientForm.age} onChange={e => setPatientForm({ ...patientForm, age: e.target.value })} />
              <Select
                label={t('profile.gender')}
                value={patientForm.gender}
                onChange={e => setPatientForm({ ...patientForm, gender: e.target.value })}
                options={[
                  { value: '', label: t('profile.genderSelect') },
                  { value: 'male', label: t('profile.genderMale') },
                  { value: 'female', label: t('profile.genderFemale') },
                  { value: 'other', label: t('profile.genderOther') },
                ]}
              />
              <Input label={t('profile.heightCm')} type="number" value={patientForm.height} onChange={e => setPatientForm({ ...patientForm, height: e.target.value })} />
              <Input label={t('profile.weightKg')} type="number" value={patientForm.weight} onChange={e => setPatientForm({ ...patientForm, weight: e.target.value })} />
              <Input label={t('profile.diagnosis')} value={patientForm.diagnosis} onChange={e => setPatientForm({ ...patientForm, diagnosis: e.target.value })} placeholder={t('profile.diagnosisPh')} />
              <Input label={t('profile.cardiacEvent')} value={patientForm.cardiac_event} onChange={e => setPatientForm({ ...patientForm, cardiac_event: e.target.value })} placeholder={t('profile.cardiacEventPh')} />
            </div>

            <h2 style={{ fontSize: 16, fontWeight: 700, marginBottom: 12 }}>{t('profile.emergencyContact')}</h2>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 14, marginBottom: 24 }}>
              <Input label={t('profile.contactName')} value={patientForm.emergency_contact_name} onChange={e => setPatientForm({ ...patientForm, emergency_contact_name: e.target.value })} />
              <Input label={t('profile.contactPhone')} value={patientForm.emergency_contact_phone} onChange={e => setPatientForm({ ...patientForm, emergency_contact_phone: e.target.value })} placeholder={t('profile.phonePlaceholder')} />
            </div>
          </>
        )}

        {isDoctor && (
          <>
            <h2 style={{ fontSize: 16, fontWeight: 700, marginBottom: 12 }}>{t('profile.professionalInfo')}</h2>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 14, marginBottom: 24 }}>
              <Input label={t('profile.hospital')} value={doctorForm.hospital_name} onChange={e => setDoctorForm({ ...doctorForm, hospital_name: e.target.value })} />
              <Input label={t('profile.specialization')} value={doctorForm.specialization} onChange={e => setDoctorForm({ ...doctorForm, specialization: e.target.value })} />
              <Input label={t('profile.license')} value={doctorForm.license_number} onChange={e => setDoctorForm({ ...doctorForm, license_number: e.target.value })} />
            </div>
          </>
        )}

        <Button onClick={handleSave} disabled={saving}>{saving ? t('common.saving') : t('profile.saveChanges')}</Button>
      </Card>
    </div>
  );
}
