/* icons.jsx — HridPindo rounded thick-line icon set (LocoHeartSync redesign).
   All icons: 24px grid, stroke = currentColor, round caps/joins, no fill.
   Friendly + legible for older users; inherits theme color via CSS `color`.
   Each icon takes { size = 24, sw = 2, style, ...rest }. */

export function Ic({ children, size = 24, sw = 2, style, ...rest }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none"
      stroke="currentColor" strokeWidth={sw} strokeLinecap="round" strokeLinejoin="round"
      style={style} aria-hidden="true" focusable="false" {...rest}>
      {children}
    </svg>
  );
}

/* ── Brand / heart ── */
export const IconHeart = (p) => (
  <Ic {...p}><path d="M12 20.5C12 20.5 3.5 15 3.5 8.8 3.5 6 5.6 4 8.1 4c1.7 0 3.1.9 3.9 2.3C12.8 4.9 14.2 4 15.9 4c2.5 0 4.6 2 4.6 4.8 0 6.2-8.5 11.7-8.5 11.7Z"/></Ic>
);
export const IconHeartPulse = (p) => (
  <Ic {...p}>
    <path d="M12 20.5C12 20.5 3.5 15 3.5 8.8 3.5 6 5.6 4 8.1 4c1.7 0 3.1.9 3.9 2.3C12.8 4.9 14.2 4 15.9 4c2.5 0 4.6 2 4.6 4.8 0 6.2-8.5 11.7-8.5 11.7Z"/>
    <path d="M3.7 11.8h3.6l1.5-2.8 2 5 1.7-3.4 1.1 1.9h5"/>
  </Ic>
);

/* ── Vitals ── */
export const IconPulse = (p) => (<Ic {...p}><path d="M2.5 12h4l2-5.5 3.2 11L15 9.5l1.4 2.5h4.1"/></Ic>);
export const IconDroplet = (p) => (<Ic {...p}><path d="M12 3.2c3.3 4 5.6 6.9 5.6 9.9A5.6 5.6 0 0 1 12 18.7a5.6 5.6 0 0 1-5.6-5.6c0-3 2.3-5.9 5.6-9.9Z"/></Ic>);
export const IconLungs = (p) => (
  <Ic {...p}>
    <path d="M12 3v7"/>
    <path d="M8.5 7.5c0 2-.4 3-1.7 4.2C5 13.2 4 14.5 4 16.8c0 1.7.9 2.7 2.4 2.7 1.7 0 2.6-1 2.6-3.2V9.7c0-1.4-.8-2.2-1.5-2.2"/>
    <path d="M15.5 7.5c0 2 .4 3 1.7 4.2 1.8 1.5 2.8 2.8 2.8 5.1 0 1.7-.9 2.7-2.4 2.7-1.7 0-2.6-1-2.6-3.2V9.7c0-1.4.8-2.2 1.5-2.2"/>
  </Ic>
);
export const IconScale = (p) => (
  <Ic {...p}><rect x="3.5" y="4.5" width="17" height="15" rx="3"/><path d="M9 9.2c0-1.6 1.3-2.9 3-2.9s3 1.3 3 2.9"/><path d="M12 9.2 13.7 7"/></Ic>
);
export const IconThermo = (p) => (<Ic {...p}><path d="M14 14.8V5a2 2 0 1 0-4 0v9.8a4 4 0 1 0 4 0Z"/><path d="M12 16.5v-6"/></Ic>);

/* ── Activity / rehab ── */
export const IconActivity = (p) => (<Ic {...p}><circle cx="13" cy="5" r="1.6"/><path d="M6 21l3-5 3 2 1-4 3 3 2 .5"/><path d="M9 11.5 11 9l2.8 1.2L16 8"/></Ic>);
export const IconWalk = (p) => (<Ic {...p}><circle cx="13" cy="4.5" r="1.6"/><path d="M11 8.5 9.5 13l2.5 2 .8 5"/><path d="M12 15l-2.5 5"/><path d="M11.4 9.5 8 11M12.4 9.2l3 1.3 1.6 2.5"/></Ic>);
export const IconPill = (p) => (<Ic {...p}><rect x="3" y="8.5" width="18" height="7" rx="3.5" transform="rotate(-45 12 12)"/><path d="M9.2 9.2 14.8 14.8"/></Ic>);

/* ── App chrome / nav ── */
export const IconHome = (p) => (<Ic {...p}><path d="M4 11.5 12 4.5l8 7"/><path d="M5.5 10.2V19a1 1 0 0 0 1 1H10v-5h4v5h3.5a1 1 0 0 0 1-1v-8.8"/></Ic>);
export const IconDoc = (p) => (<Ic {...p}><path d="M6 3.5h7l5 5V20a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V4.5a1 1 0 0 1 1-1Z"/><path d="M13 3.5V8.5h5"/><path d="M8.5 13h7M8.5 16.5h5"/></Ic>);
export const IconChat = (p) => (<Ic {...p}><path d="M4.5 17V6.5a2 2 0 0 1 2-2h11a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H8.5L4.5 19Z"/><path d="M8.5 9h7M8.5 12h4"/></Ic>);
export const IconCalendar = (p) => (<Ic {...p}><rect x="4" y="5.5" width="16" height="14.5" rx="2.5"/><path d="M4 9.5h16M8.5 3.5v4M15.5 3.5v4"/></Ic>);
export const IconBell = (p) => (<Ic {...p}><path d="M6.5 16V11a5.5 5.5 0 0 1 11 0v5l1.5 2H5l1.5-2Z"/><path d="M10 19a2 2 0 0 0 4 0"/></Ic>);
export const IconVideo = (p) => (<Ic {...p}><rect x="3.5" y="6.5" width="12" height="11" rx="2.5"/><path d="M15.5 10.5 20.5 7.5v9l-5-3"/></Ic>);
export const IconVideoOff = (p) => (<Ic {...p}><path d="M3.5 6.5h9a2.5 2.5 0 0 1 2.5 2.5v.5m0 4v.5a2.5 2.5 0 0 1-2.5 2.5h-6A2.5 2.5 0 0 1 4 13.5"/><path d="M15.5 10.5 20.5 7.5v9l-3-1.8"/><path d="M3 3l18 18"/></Ic>);
export const IconUser = (p) => (<Ic {...p}><circle cx="12" cy="8.5" r="3.5"/><path d="M5.5 19.5c.7-3.3 3.3-5 6.5-5s5.8 1.7 6.5 5"/></Ic>);
export const IconUsers = (p) => (<Ic {...p}><circle cx="9" cy="8.5" r="3"/><path d="M3.5 19c.6-2.8 2.7-4.3 5.5-4.3s4.9 1.5 5.5 4.3"/><path d="M16 6.2a3 3 0 0 1 0 5.6M17.5 14.9c1.9.5 3.2 1.9 3.6 4.1"/></Ic>);
export const IconShield = (p) => (<Ic {...p}><path d="M12 3.5 19 6v5c0 4.6-3 7.8-7 9.5-4-1.7-7-4.9-7-9.5V6l7-2.5Z"/><path d="M9 11.8l2 2 4-4"/></Ic>);
export const IconChart = (p) => (<Ic {...p}><path d="M4 4.5V20h16"/><path d="M7.5 15l3-4 3 2 4-6"/></Ic>);
export const IconCheck = (p) => (<Ic {...p}><path d="M5 12.5l4.5 4.5L19 7"/></Ic>);
export const IconPlus = (p) => (<Ic {...p}><path d="M12 5v14M5 12h14"/></Ic>);
export const IconChevron = (p) => (<Ic {...p}><path d="M9 6l6 6-6 6"/></Ic>);
export const IconChevronDown = (p) => (<Ic {...p}><path d="M6 9l6 6 6-6"/></Ic>);
export const IconArrowRight = (p) => (<Ic {...p}><path d="M5 12h14M13 6l6 6-6 6"/></Ic>);
export const IconSettings = (p) => (<Ic {...p}><circle cx="12" cy="12" r="3"/><path d="M12 2.5v3M12 18.5v3M4.2 7l2.6 1.5M17.2 15.5 19.8 17M4.2 17l2.6-1.5M17.2 8.5 19.8 7"/></Ic>);
export const IconPhone = (p) => (<Ic {...p}><path d="M5 4.5h3.5l1.5 4-2 1.5a11 11 0 0 0 5 5l1.5-2 4 1.5V19a1.5 1.5 0 0 1-1.6 1.5C10.5 20.2 4 13.7 3.5 6.1A1.5 1.5 0 0 1 5 4.5Z"/></Ic>);
export const IconPhoneOff = (p) => (<Ic {...p}><path d="M9.5 4.8 8.5 4.5H5A1.5 1.5 0 0 0 3.5 6.1c.2 2.6 1 5 2.3 7M8 11a11 11 0 0 0 5 5l1.5-2 4 1.5V19a1.5 1.5 0 0 1-1.6 1.5 16.5 16.5 0 0 1-5.4-1.4"/><path d="M3 3l18 18"/></Ic>);
export const IconStethoscope = (p) => (<Ic {...p}><path d="M5 4v4a3.5 3.5 0 0 0 7 0V4"/><path d="M8.5 11.5v2a4.5 4.5 0 0 0 9 0v-2"/><circle cx="18.5" cy="9.5" r="2"/></Ic>);

/* ── Utility ── */
export const IconSearch = (p) => (<Ic {...p}><circle cx="11" cy="11" r="6.5"/><path d="m20 20-4.2-4.2"/></Ic>);
export const IconX = (p) => (<Ic {...p}><path d="M6 6l12 12M18 6 6 18"/></Ic>);
export const IconMenu = (p) => (<Ic {...p}><path d="M4 7h16M4 12h16M4 17h16"/></Ic>);
export const IconLogout = (p) => (<Ic {...p}><path d="M14 5.5H6.5a1.5 1.5 0 0 0-1.5 1.5v10a1.5 1.5 0 0 0 1.5 1.5H14"/><path d="M17 8.5 20.5 12 17 15.5M10 12h10.5"/></Ic>);
export const IconGlobe = (p) => (<Ic {...p}><circle cx="12" cy="12" r="8.5"/><path d="M3.5 12h17M12 3.5c2.4 2.3 3.6 5.3 3.6 8.5S14.4 18.2 12 20.5c-2.4-2.3-3.6-5.3-3.6-8.5S9.6 5.8 12 3.5Z"/></Ic>);
export const IconSun = (p) => (<Ic {...p}><circle cx="12" cy="12" r="4"/><path d="M12 2.5v2.5M12 19v2.5M4.6 4.6l1.8 1.8M17.6 17.6l1.8 1.8M2.5 12H5M19 12h2.5M4.6 19.4l1.8-1.8M17.6 6.4l1.8-1.8"/></Ic>);
export const IconMoon = (p) => (<Ic {...p}><path d="M20 13.5A8 8 0 1 1 10.5 4a6.5 6.5 0 0 0 9.5 9.5Z"/></Ic>);
export const IconEdit = (p) => (<Ic {...p}><path d="M5 19h3l9.5-9.5a2.1 2.1 0 0 0-3-3L5 16v3Z"/><path d="M13.5 6.5l3 3"/></Ic>);
export const IconTrash = (p) => (<Ic {...p}><path d="M4.5 6.5h15M9 6.5V5a1.5 1.5 0 0 1 1.5-1.5h3A1.5 1.5 0 0 1 15 5v1.5M6.5 6.5 7.3 19a1.5 1.5 0 0 0 1.5 1.4h6.4a1.5 1.5 0 0 0 1.5-1.4l.8-12.5"/></Ic>);
export const IconClock = (p) => (<Ic {...p}><circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/></Ic>);
export const IconMail = (p) => (<Ic {...p}><rect x="3.5" y="5.5" width="17" height="13" rx="2.5"/><path d="m4.5 7 7.5 5.5L19.5 7"/></Ic>);
export const IconLock = (p) => (<Ic {...p}><rect x="4.5" y="10.5" width="15" height="9.5" rx="2.5"/><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5"/></Ic>);
export const IconAlert = (p) => (<Ic {...p}><path d="M12 4 21 19H3L12 4Z"/><path d="M12 10v4M12 16.5v.5"/></Ic>);
export const IconInfo = (p) => (<Ic {...p}><circle cx="12" cy="12" r="8.5"/><path d="M12 11v5M12 8v.5"/></Ic>);
export const IconDownload = (p) => (<Ic {...p}><path d="M12 4v11M7.5 11 12 15.5 16.5 11M5 19.5h14"/></Ic>);
export const IconUpload = (p) => (<Ic {...p}><path d="M12 15.5v-11M7.5 9 12 4.5 16.5 9M5 19.5h14"/></Ic>);
export const IconMic = (p) => (<Ic {...p}><rect x="9" y="3.5" width="6" height="11" rx="3"/><path d="M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v2.5"/></Ic>);
export const IconMicOff = (p) => (<Ic {...p}><path d="M15 9.5V6.5a3 3 0 0 0-5.9-.7M9 9.8v1.7a3 3 0 0 0 4.5 2.6"/><path d="M5.5 11.5a6.5 6.5 0 0 0 9.7 5.6M18.5 11.5c0 .8-.1 1.5-.4 2.2M12 18v2.5"/><path d="M3 3l18 18"/></Ic>);
export const IconCamera = (p) => (<Ic {...p}><path d="M4 8.5h3l1.5-2.5h7L17 8.5h3a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1Z"/><circle cx="12" cy="13" r="3.2"/></Ic>);
export const IconSend = (p) => (<Ic {...p}><path d="M20 4 3.5 11.5l6 2.2 2.2 6L20 4Z"/><path d="m9.5 13.7 3-3"/></Ic>);
export const IconStar = (p) => (<Ic {...p}><path d="M12 4.5l2.3 4.8 5.2.7-3.8 3.6 1 5.1L12 16.9 7.3 18.7l1-5.1L4.5 10l5.2-.7L12 4.5Z"/></Ic>);
export const IconFlame = (p) => (<Ic {...p}><path d="M12 3.5c2.5 3 4.5 5.4 4.5 8.8a4.5 4.5 0 1 1-9 0c0-1.4.5-2.5 1.3-3.5.3 1 .9 1.7 1.7 2 0-2.6.5-5 1.5-7.3Z"/></Ic>);

/* ── Animated beating-heart logo (brand mark) ──
   Heart outline + an ECG pulse that draws across it. `beat` enables motion
   (paused for reduced-motion via the .lhs-heartlogo CSS rule). */
export function HeartLogo({ size = 40, color = 'currentColor', beat = true, stroke = 2.1, style }) {
  return (
    <span className="lhs-heartlogo" style={{ display: 'inline-flex', color, ...style }}>
      <svg width={size} height={size} viewBox="0 0 24 24" fill="none" aria-hidden="true"
        style={{ animation: beat ? 'hb 1.6s ease-in-out infinite' : 'none', transformOrigin: '12px 12px' }}>
        <path d="M12 20.5C12 20.5 3.5 15 3.5 8.8 3.5 6 5.6 4 8.1 4c1.7 0 3.1.9 3.9 2.3C12.8 4.9 14.2 4 15.9 4c2.5 0 4.6 2 4.6 4.8 0 6.2-8.5 11.7-8.5 11.7Z"
          stroke={color} strokeWidth={stroke} strokeLinejoin="round" strokeLinecap="round"/>
        <path d="M3.9 11.7h3.4l1.5-2.9 2 5.2 1.7-3.5 1.1 2h5"
          stroke={color} strokeWidth={stroke} strokeLinejoin="round" strokeLinecap="round"
          style={{ animation: beat ? 'hbpulse 1.6s ease-in-out infinite' : 'none' }}/>
      </svg>
    </span>
  );
}
