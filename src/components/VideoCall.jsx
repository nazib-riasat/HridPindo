import { useEffect, useRef, useState } from 'react';
import { humaneError } from '../lib/humaneError';
// NOTE: agora-rtc-sdk-ng is loaded via dynamic import() when a call starts —
// it is by far the heaviest dependency and must stay out of the main bundle
// (IMPROVEMENTS F3 / plan §6.4 bundle-size advisory).
import { IconMic, IconMicOff, IconVideo, IconVideoOff, IconPhoneOff } from './Icons';
import { supabase } from '../lib/supabase';
import { useI18n } from '../i18n';

const APP_ID = import.meta.env.VITE_AGORA_APP_ID || '';
const SUPABASE_URL = import.meta.env.VITE_SUPABASE_URL || '';
const SUPABASE_ANON = import.meta.env.VITE_SUPABASE_ANON_KEY || '';
const TOKEN_ENDPOINT = `${SUPABASE_URL}/functions/v1/agora-token`;

async function fetchAgoraToken(channel, uid) {
  const { data: { session } } = await supabase.auth.getSession();
  if (!session) throw new Error('Not signed in');
  const res = await fetch(`${TOKEN_ENDPOINT}?channel=${encodeURIComponent(channel)}&uid=${uid}`, {
    headers: {
      Authorization: `Bearer ${session.access_token}`,
      apikey: SUPABASE_ANON,
    },
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(body.error || `Token fetch failed (${res.status})`);
  return body;
}

export default function VideoCall({ open, channel, uid, displayName, onEnd }) {
  const { t } = useI18n();
  const clientRef = useRef(null);
  const localTracksRef = useRef({ audio: null, video: null });
  const localVideoRef = useRef(null);
  const remoteContainerRef = useRef(null);
  const [remoteUsers, setRemoteUsers] = useState([]);
  const [joined, setJoined] = useState(false);
  const [muted, setMuted] = useState(false);
  const [cameraOff, setCameraOff] = useState(false);
  const [err, setErr] = useState('');

  useEffect(() => {
    if (!open || !channel) return;
    if (!APP_ID) { setErr(t('videoCall.appIdMissing')); return; }

    let cancelled = false;
    const safeUid = typeof uid === 'number' ? uid : Math.floor(Math.random() * 1e9);

    (async () => {
      try {
        // Heavy SDK loads only now — when a call actually starts.
        const { default: AgoraRTC } = await import('agora-rtc-sdk-ng');
        if (cancelled) return;

        const client = AgoraRTC.createClient({ mode: 'rtc', codec: 'vp8' });
        clientRef.current = client;

        const handlePublished = async (user, mediaType) => {
          await client.subscribe(user, mediaType);
          setRemoteUsers(prev => {
            const without = prev.filter(u => u.uid !== user.uid);
            return [...without, user];
          });
          if (mediaType === 'audio') user.audioTrack?.play();
        };
        const handleUnpublished = (user) => {
          setRemoteUsers(prev => prev.filter(u => u.uid !== user.uid));
        };
        const handleLeft = (user) => {
          setRemoteUsers(prev => prev.filter(u => u.uid !== user.uid));
        };
        const handleWillExpire = async () => {
          try {
            const { token: fresh } = await fetchAgoraToken(channel, safeUid);
            await client.renewToken(fresh);
          } catch (e) { console.error('agora token renew failed', e); }
        };

        client.on('user-published', handlePublished);
        client.on('user-unpublished', handleUnpublished);
        client.on('user-left', handleLeft);
        client.on('token-privilege-will-expire', handleWillExpire);

        const { token } = await fetchAgoraToken(channel, safeUid);
        if (cancelled) return;
        await client.join(APP_ID, channel, token, safeUid);
        if (cancelled) { await client.leave(); return; }

        const [audioTrack, videoTrack] = await AgoraRTC.createMicrophoneAndCameraTracks();
        localTracksRef.current = { audio: audioTrack, video: videoTrack };
        if (localVideoRef.current) videoTrack.play(localVideoRef.current);
        await client.publish([audioTrack, videoTrack]);
        if (cancelled) return;
        setJoined(true);
      } catch (e) {
        if (!cancelled) setErr(humaneError(e, t('videoCall.joinFailed')));
      }
    })();

    return () => {
      cancelled = true;
      const client = clientRef.current;
      clientRef.current = null;
      (async () => {
        try {
          const { audio, video } = localTracksRef.current;
          audio?.stop(); audio?.close();
          video?.stop(); video?.close();
          if (client) {
            client.removeAllListeners();
            await client.leave();
          }
        } catch {}
      })();
      localTracksRef.current = { audio: null, video: null };
      setJoined(false);
      setRemoteUsers([]);
    };
  }, [open, channel, uid]);

  useEffect(() => {
    remoteUsers.forEach(u => {
      const el = document.getElementById(`agora-remote-${u.uid}`);
      if (el && u.videoTrack) u.videoTrack.play(el);
    });
  }, [remoteUsers]);

  const toggleMute = async () => {
    const t = localTracksRef.current.audio;
    if (!t) return;
    await t.setMuted(!muted);
    setMuted(!muted);
  };
  const toggleCamera = async () => {
    const t = localTracksRef.current.video;
    if (!t) return;
    await t.setMuted(!cameraOff);
    setCameraOff(!cameraOff);
  };

  if (!open) return null;

  return (
    <div style={{
      position: 'fixed', inset: 0, zIndex: 9999, background: '#0b1220',
      display: 'flex', flexDirection: 'column',
    }}>
      <div style={{
        padding: '14px 20px', color: 'var(--on-accent)', display: 'flex',
        justifyContent: 'space-between', alignItems: 'center',
        background: 'rgba(0,0,0,0.35)',
      }}>
        <div>
          <div style={{ fontSize: 14, fontWeight: 700 }}>{t('videoCall.title')}</div>
          <div style={{ fontSize: 12, opacity: 0.7 }}>{t('videoCall.channel')}: {channel}{displayName ? ` · ${displayName}` : ''}</div>
        </div>
        <div style={{ fontSize: 12, color: joined ? '#34d399' : '#fbbf24' }}>
          {err ? `● ${t('videoCall.error')}` : joined ? `● ${t('videoCall.live')}` : `● ${t('videoCall.connecting')}`}
        </div>
      </div>

      <div
        ref={remoteContainerRef}
        style={{
          flex: 1, display: 'grid', gap: 8, padding: 16,
          gridTemplateColumns: remoteUsers.length === 0 ? '1fr' : 'repeat(auto-fit, minmax(260px, 1fr))',
          alignContent: 'center',
        }}
      >
        {remoteUsers.length === 0 && (
          <div style={{
            display: 'flex', alignItems: 'center', justifyContent: 'center',
            color: '#cbd5e1', fontSize: 14, minHeight: 200,
          }}>
            {err ? err : t('videoCall.waiting')}
          </div>
        )}
        {remoteUsers.map(u => (
          <div
            key={u.uid}
            id={`agora-remote-${u.uid}`}
            style={{
              background: '#000', borderRadius: 14, overflow: 'hidden',
              aspectRatio: '16 / 9', width: '100%',
            }}
          />
        ))}
      </div>

      <div style={{
        position: 'absolute', right: 16, bottom: 96, width: 180, aspectRatio: '4 / 3',
        borderRadius: 12, overflow: 'hidden', background: '#000',
        border: '2px solid rgba(255,255,255,0.2)', boxShadow: '0 6px 24px rgba(0,0,0,0.4)',
      }}>
        <div ref={localVideoRef} style={{ width: '100%', height: '100%' }} />
        {cameraOff && (
          <div style={{
            position: 'absolute', inset: 0, background: '#111',
            display: 'flex', alignItems: 'center', justifyContent: 'center',
            color: '#cbd5e1', fontSize: 12,
          }}>{t('videoCall.cameraOff')}</div>
        )}
      </div>

      <div style={{
        display: 'flex', gap: 12, justifyContent: 'center', padding: '16px 20px 24px',
        background: 'rgba(0,0,0,0.35)',
      }}>
        <button onClick={toggleMute} style={ctrlBtn(muted)}>{muted ? <><IconMicOff size={18} /> {t('videoCall.unmute')}</> : <><IconMic size={18} /> {t('videoCall.mute')}</>}</button>
        <button onClick={toggleCamera} style={ctrlBtn(cameraOff)}>{cameraOff ? <><IconVideoOff size={18} /> {t('videoCall.cameraOnBtn')}</> : <><IconVideo size={18} /> {t('videoCall.cameraOffBtn')}</>}</button>
        <button onClick={onEnd} style={{ ...ctrlBtn(false), background: '#dc2626', border: '1px solid #dc2626', color: '#fff' }}><IconPhoneOff size={18} /> {t('videoCall.endCall')}</button>
      </div>
    </div>
  );
}

function ctrlBtn(active) {
  return {
    padding: '12px 18px', borderRadius: 999, cursor: 'pointer',
    background: active ? '#fbbf24' : 'rgba(255,255,255,0.12)',
    color: active ? '#111' : '#fff',
    border: `1px solid ${active ? '#fbbf24' : 'rgba(255,255,255,0.25)'}`,
    fontWeight: 700, fontSize: 14,
    display: 'inline-flex', alignItems: 'center', gap: 8, fontFamily: 'var(--font-sans)',
  };
}
