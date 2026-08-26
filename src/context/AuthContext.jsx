import { createContext, useContext, useState, useEffect } from 'react';
import { humaneError } from '../lib/humaneError';
import { supabase } from '../lib/supabase';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null);
  const [profile, setProfile] = useState(null);
  const [loading, setLoading] = useState(true);
  const [profileError, setProfileError] = useState('');

  useEffect(() => {
    let currentAuthId = null;

    supabase.auth.getSession().then(({ data: { session } }) => {
      setUser(session?.user ?? null);
      if (session?.user) {
        currentAuthId = session.user.id;
        fetchProfile(session.user);
      } else {
        setLoading(false);
      }
    });

    const { data: { subscription } } = supabase.auth.onAuthStateChange((event, session) => {
      const nextUser = session?.user ?? null;
      setUser(nextUser);

      if (!nextUser) {
        currentAuthId = null;
        setProfile(null);
        setProfileError('');
        setLoading(false);
        return;
      }

      // Only refetch when the signed-in identity actually changes.
      // TOKEN_REFRESHED / USER_UPDATED fire on tab focus — ignore them to avoid flicker.
      if (event === 'SIGNED_IN' && nextUser.id !== currentAuthId) {
        currentAuthId = nextUser.id;
        fetchProfile(nextUser);
      } else {
        currentAuthId = nextUser.id;
      }
    });

    return () => subscription.unsubscribe();
  }, []);

  async function fetchProfile(authUser) {
    setLoading(true);
    setProfileError('');
    try {
      let row = await findUserByAuthId(authUser.id);
      if (!row) row = await ensureUserRow(authUser);
      if (!row) throw new Error('Could not load or create user record.');
      await ensureRoleRow(row);
      const fresh = await loadFullProfile(row.id);
      setProfile(fresh || row);
    } catch (err) {
      console.error('Profile fetch error:', err);
      setProfileError(humaneError(err, 'Failed to load profile.'));
      setProfile(null);
    } finally {
      setLoading(false);
    }
  }

  async function findUserByAuthId(authId) {
    const { data, error } = await supabase
      .from('users')
      .select('id, auth_id, email, role')
      .eq('auth_id', authId)
      .maybeSingle();
    if (error) { console.error('findUserByAuthId error', error); return null; }
    return data;
  }

  async function loadFullProfile(userId) {
    const { data, error } = await supabase
      .from('users')
      .select('*, patients!patients_user_id_fkey(*), doctors(*)')
      .eq('id', userId)
      .maybeSingle();
    if (error) { console.error('loadFullProfile error', error); return null; }
    if (!data) return null;
    // PostgREST returns one-to-one embeds as a single object; normalize to arrays
    // so call sites can keep using `profile.patients[0]` / `profile.doctors[0]`.
    const asArray = (v) => (v == null ? [] : Array.isArray(v) ? v : [v]);
    data.patients = asArray(data.patients);
    data.doctors = asArray(data.doctors);
    return data;
  }

  async function ensureUserRow(authUser) {
    const meta = authUser.user_metadata || {};
    const role = meta.role === 'doctor' ? 'doctor' : 'patient';
    const fullName = meta.full_name || authUser.email?.split('@')[0] || 'New User';
    const email = authUser.email;

    const { data: byEmail } = await supabase
      .from('users')
      .select('id, auth_id, email, role')
      .eq('email', email)
      .maybeSingle();

    if (byEmail) {
      if (byEmail.auth_id !== authUser.id) {
        const { error: upErr } = await supabase
          .from('users')
          .update({ auth_id: authUser.id, updated_at: new Date().toISOString() })
          .eq('id', byEmail.id);
        if (upErr) console.error('users relink error', upErr);
      }
      return { ...byEmail, auth_id: authUser.id };
    }

    const { data: inserted, error: insErr } = await supabase
      .from('users')
      .insert({ auth_id: authUser.id, role, full_name: fullName, email })
      .select('id, auth_id, email, role')
      .single();

    if (insErr) {
      console.error('users insert failed', insErr);
      throw new Error(`Could not create user row: ${humaneError(insErr)}`);
    }
    return inserted;
  }

  async function ensureRoleRow(userRow) {
    if (!userRow?.id) return;
    if (userRow.role === 'doctor') {
      const { data: d } = await supabase.from('doctors').select('user_id').eq('user_id', userRow.id).maybeSingle();
      if (!d) {
        const { error } = await supabase.from('doctors').insert({ user_id: userRow.id });
        if (error) console.error('doctors insert failed', error);
      }
    } else {
      const { data: p } = await supabase.from('patients').select('user_id').eq('user_id', userRow.id).maybeSingle();
      if (!p) {
        const { error } = await supabase.from('patients').insert({ user_id: userRow.id });
        if (error) console.error('patients insert failed', error);
      }
    }
  }

  async function signUpWithPassword({ email, password, role, fullName }) {
    const { data, error } = await supabase.auth.signUp({
      email,
      password,
      options: { data: { role, full_name: fullName } },
    });
    if (error) throw error;
    return data;
  }

  async function signInWithPassword({ email, password }) {
    const { data, error } = await supabase.auth.signInWithPassword({ email, password });
    if (error) throw error;
    return data;
  }

  async function sendPasswordReset(email) {
    const { error } = await supabase.auth.resetPasswordForEmail(email, {
      redirectTo: `${window.location.origin}/auth/reset`,
    });
    if (error) throw error;
  }

  async function updatePassword(newPassword) {
    const { error } = await supabase.auth.updateUser({ password: newPassword });
    if (error) throw error;
  }

  // Restored from the initial commit (was dropped in the "Database
  // connection" auth rewrite). Redirects to /auth/callback, which
  // routes by role. On return, fetchProfile() relinks the existing
  // users row to this auth_id by email, so signing in with Google as
  // an existing account's email lands in that account with its role.
  async function signInWithGoogle() {
    const { data, error } = await supabase.auth.signInWithOAuth({
      provider: 'google',
      options: { redirectTo: `${window.location.origin}/auth/callback` },
    });
    if (error) throw error;
    return data;
  }

  async function verifySignupOtp({ email, token }) {
    const { data, error } = await supabase.auth.verifyOtp({
      email,
      token,
      type: 'signup',
    });
    if (error) throw error;
    return data;
  }

  async function resendSignupOtp({ email }) {
    const { error } = await supabase.auth.resend({ type: 'signup', email });
    if (error) throw error;
  }

  async function finishSignup() {
    const { data: { session } } = await supabase.auth.getSession();
    if (!session?.user) throw new Error('No active session after verification.');
    setUser(session.user);
    await fetchProfile(session.user);
  }

  async function refreshProfile() {
    const { data: { session } } = await supabase.auth.getSession();
    if (session?.user) await fetchProfile(session.user);
  }

  async function signOut() {
    await supabase.auth.signOut();
    setUser(null);
    setProfile(null);
    setProfileError('');
  }

  const value = {
    user,
    profile,
    loading,
    profileError,
    signUpWithPassword,
    signInWithPassword,
    sendPasswordReset,
    updatePassword,
    signInWithGoogle,
    verifySignupOtp,
    resendSignupOtp,
    finishSignup,
    refreshProfile,
    signOut,
    isDoctor: profile?.role === 'doctor',
    isPatient: profile?.role === 'patient',
  };

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used within AuthProvider');
  return ctx;
}
