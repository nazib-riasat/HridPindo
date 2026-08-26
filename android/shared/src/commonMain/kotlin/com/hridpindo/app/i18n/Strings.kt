package com.hridpindo.app.i18n


/** Supported UI languages, mirroring the web app (English / Bangla). */
enum class Lang(val code: String, val label: String) {
    EN("en", "EN"),
    BN("bn", "বাং");

    companion object {
        fun from(code: String?) = if (code == "bn") BN else EN
    }
}

/**
 * Type-safe UI strings, mirroring the web i18n (`src/i18n/{en,bn}.js`).
 * Bangla should be reconciled against the web `bn.js` over time (the user is
 * the Bangla domain authority).
 *
 * ⚠️ THIS MUST STAY AN INTERFACE + OBJECTS — DO NOT turn it back into a
 * `data class Strings(val a: String, …)`. With 329 entries, the generated
 * constructor needs 330 argument registers, but a Dalvik `invoke-range`
 * encodes its register count in ONE BYTE. D8 truncates 330 -> 74 without
 * complaining, so the app compiles, dexes, installs — and then dies at first
 * use with `VerifyError: Rejecting invocation, expected 74 argument
 * registers, method signature has 75 or more`. JVM unit tests never catch it
 * because nothing on the JVM side constructs this class. (Crash 2026-07-24.)
 *
 * As an interface with `object` implementations there is no constructor call
 * at all, so the catalog can grow without limit.
 */
interface Strings {
    val appName: String
    // common
    val loading: String
    val save: String
    val cancel: String
    val retry: String
    val signOut: String
    val somethingWrong: String
    val comingSoon: String
    // auth
    val email: String
    val password: String
    val fullName: String
    val signIn: String
    val signUp: String
    val welcomeBack: String
    val loginSubtitle: String
    val signupSubtitle: String
    val noAccountQ: String
    val haveAccountQ: String
    val forgotPassword: String
    val signingIn: String
    val creatingAccount: String
    // nav
    val navDashboard: String
    val navVitals: String
    val navExercise: String
    val navMedication: String
    val navRecords: String
    val navChat: String
    val navProfile: String
    // dashboard
    val hello: String
    val riskProfile: String
    val riskLow: String
    val riskModerate: String
    val riskHigh: String
    val riskUnknown: String
    val latestReadings: String
    val noReadingsYet: String
    val nextConsultation: String
    val noUpcomingConsultation: String
    // doctor messages (broadcasts)
    val notificationsTitle: String
    val notificationsNew: String
    val notificationsFrom: String
    val notificationsMarkRead: String
    // vitals
    val heartRate: String
    val bloodPressure: String
    val spo2: String
    val weightLabel: String
    val glucose: String
    val temperature: String
    val respRate: String
    val hrv: String
    val logVitals: String
    val logVitalsTitle: String
    val noVitalsYet: String
    val enterAtLeastOne: String
    // exercise
    val noExercises: String
    val target: String
    val minUnit: String
    val logSession: String
    val sessionTitle: String
    val durationMin: String
    val avgHr: String
    val maxHr: String
    val anySymptoms: String
    val symChestPain: String
    val symDizziness: String
    val symPalpitations: String
    val symSob: String
    val targetHr: String
    val sessionLogged: String
    // medication
    val noMedications: String
    val taken: String
    val skip: String
    val logged: String
    // records
    val noRecords: String
    val parsed: String
    val notParsed: String
    // AI document parse → approve → apply
    val parseWithAi: String
    val viewAiData: String
    val ocrReading: String
    val ocrVitalsDetected: String
    val ocrNoVitals: String
    val ocrLabValues: String
    val ocrMedications: String
    val ocrDiagnosis: String
    val ocrFindings: String
    val ocrRecommendations: String
    val medsReviewNote: String
    val approveApply: String
    val approveAgain: String
    val approving: String
    val approveHint: String
    val approvedTag: String
    val approvedByDoctor: String
    val approvedByPatient: String
    val addedVitalsLabs: String
    val addedVitals: String
    val addedLabs: String
    val approvedNoData: String
    val closeLabel: String
    val uploadComingSoon: String
    // profile
    val account: String
    val ageLabel: String
    val genderLabel: String
    val diagnosis: String
    val cardiacEvent: String
    val restingHr: String
    val peakHr: String
    // chat
    val chatDisclaimer: String
    val chatPoweredBy: String
    val chatEmpty: String
    val chatHint: String
    val send: String
    val continueWithGoogle: String
    // measure HR (camera-PPG, Phase 1.5)
    val measureHr: String
    val measureWithCamera: String
    val ppgGuide: String
    val start: String
    val measuring: String
    val analyzing: String
    val signalQuality: String
    val wellnessHr: String
    val saveToVitals: String
    val measureAgain: String
    val cameraNeeded: String
    val grantPermission: String
    val savedLabel: String
    val poorSignal: String
    val signalGood: String
    val signalWeak: String
    val cameraView: String
    val livePulse: String
    val lowConfidence: String
    // walk tests (6MWT, Phase 1.5)
    val walkTests: String
    val sixMinWalk: String
    val twoMinWalk: String
    val calibrate: String
    val calibrateDesc: String
    val courseLengthM: String
    val startCalibration: String
    val stepLength: String
    val notCalibrated: String
    val stopBtn: String
    val distance: String
    val stepsLabel: String
    val walkGuide: String
    val walkWellness: String
    val saveToRecord: String
    val activityPermNeeded: String
    val needCalibration: String
    val stepCounterUnavailable: String
    val done: String
    // passive walk monitor (Health Connect, Phase 1.5 auto-detect)
    val passiveWalkTitle: String
    val passiveWalkDesc: String
    val passiveBestToday: String
    val passiveNoneYet: String
    val passiveConnect: String
    val passiveUnavailable: String
    // movement tests (STS / TUG / gait, Phase 1.5)
    val movementTests: String
    val movementWellness: String
    val stsTitle: String
    val tugTitle: String
    val gaitTitle: String
    val stsDesc: String
    val tugDesc: String
    val gaitDesc: String
    val chooseMethod: String
    val methodCamera: String
    val methodMotion: String
    val methodManual: String
    val poseConsentTitle: String
    val poseConsentBody: String
    val poseConsentPdpo: String
    val poseConsentAgree: String
    val poseConsentDecline: String
    val frameGuide: String
    val inFrameLabel: String
    val stepIntoView: String
    val kneeAngleLabel: String
    val standsLabel: String
    val holdChestGuide: String
    val manualStsGuide: String
    val tugGuide: String
    val gaitGuide: String
    val distanceMeters: String
    val timeLabel: String
    val gaitSpeedLabel: String
    val confirmAdjust: String
    val again: String
    val switchCamera: String
    val cameraFrontLabel: String
    val cameraBackLabel: String
    // validation harness (study mode, Phase 1.5)
    val studyMode: String
    val studyModeDesc: String
    val openValidation: String
    val validationTitle: String
    val validationIntro: String
    val refPulseLabel: String
    val refDistanceLabel: String
    val refSecondsLabel: String
    val refOptionalHint: String
    val pairsLabel: String
    val subjectsLabel: String
    val biasLabel: String
    val loaLabel: String
    val iccLabel: String
    val maeLabel: String
    val rmseLabel: String
    val mapeLabel: String
    val mcidLabel: String
    val mcidPendingNote: String
    val verdictFit: String
    val verdictNotFit: String
    val verdictNoMcid: String
    val notEnoughPairs: String
    val exportCsv: String
    val noPairsYet: String
    val resultsSavedLabel: String
    // appearance
    val appearance: String
    // vitals current/history
    val vitalsCurrent: String
    val vitalsHistory: String
    // chat voice
    val speakResponses: String
    val voiceUnavailable: String
    // records upload
    val uploadDoc: String
    val uploadingLabel: String
    val uploadFailed: String
    // video call
    val joinVideoCall: String
    val videoConnecting: String
    val videoWaiting: String
    val endCall: String
    val videoPermNeeded: String
    // auth validation
    val authEnterCredentials: String
    val authFillAll: String
    val authPasswordShort: String
    val authAccountCreated: String
    // vitals plausibility guard
    val unusualValueWarn: String
    val saveAnyway: String
    // BLE heart-rate strap (Block 2) — device manager
    val deviceTitle: String
    val deviceIntro: String
    val btPermNeeded: String
    val btGrant: String
    val btOff: String
    val scan: String
    val scanningLabel: String
    val noStrapsFound: String
    val connect: String
    val disconnect: String
    val forgetDevice: String
    val stateConnected: String
    val stateConnecting: String
    val stateReconnecting: String
    val stateDisconnected: String
    val batteryLabel: String
    val strapContactLost: String
    val strapWearHint: String
    val liveHr: String
    val bpmUnit: String
    // strap resting HR capture
    val strapRestingTitle: String
    val strapRestingDesc: String
    val strapRestingStart: String
    val strapRestingRunning: String
    val strapRestingSaved: String
    val strapNeeded: String
    val openDeviceManager: String
    // live exercise session (strap)
    val hrLiveTitle: String
    val hrLiveDesc: String
    val pickExercise: String
    val freeSession: String
    val targetZone: String
    val noTargetZone: String
    val startSession: String
    val stopSession: String
    val elapsed: String
    val zoneBelow: String
    val zoneIn: String
    val zoneAbove: String
    val inZoneTime: String
    val recoveryTitle: String
    val recoveryDesc: String
    val recoverySkip: String
    val hrrLabel: String
    val logRehabSession: String
    val strapSessionSaved: String
    // research study capture
    val studyCaptureTitle: String
    val studyCaptureIntro: String
    val subjectCode: String
    val cohortLabel: String
    val cohortHealthy: String
    val cohortCardiac: String
    val sexLabel: String
    val sexM: String
    val sexF: String
    val fitzpatrickLabel: String
    val betaBlockerLabel: String
    val restingHrOptional: String
    val phaseDurations: String
    val restMinLabel: String
    val walkMinLabel: String
    val recoveryMinLabel: String
    val beginStudySession: String
    val phaseRest: String
    val phaseWalk: String
    val phaseRecovery: String
    val phaseDone: String
    val nextPhase: String
    val tapMarker: String
    val fingerOnCamera: String
    val pocketPhone: String
    val studySaved: String
    val sessionFiles: String
    val shareFiles: String
    val deleteFile: String
    val gridRowsLabel: String
    val subjectCodeRequired: String
    val studyStrapFirst: String
    val researchSessionEntry: String
    // 2026-07-17 product-ready batch: battery exemption, sync status,
    // STS countdown, doctor-assigned tests, Health Connect privacy note
    val batteryOptTitle: String
    val batteryOptBody: String
    val batteryOptBtn: String
    val syncTitle: String
    val syncWaiting: String
    val syncAllDone: String
    val syncNow: String
    val syncSessionsWord: String
    val syncSamplesWord: String
    val getReady: String
    val assignedTestsTitle: String
    val assignedTestsHint: String
    val hcPrivacyTitle: String
    val hcPrivacyBody: String

    // email verification
    val verifyEmailTitle: String
    val verifyEmailSubtitle: String
    val verificationCode: String
    val verifyAndContinue: String
    val verifying: String
    val resendCode: String
    val codeResent: String
    val codeHint: String
    val authCodeInvalid: String
    val authEmailNotConfirmed: String
    val authBack: String
    val authEmailRateLimited: String
    val syncFailed: String
    val syncRetryHint: String

    // ── Continuous capture (Block 3.2) ──
    // ── Wellbeing: screening, tobacco, education (CR gap analysis) ──
    val wellbeingTitle: String
    val wellbeingCheckTitle: String
    val wellbeingCheckHint: String
    val wellbeingMood: String
    val wellbeingWorry: String
    val wellbeingRecall: String
    val wellbeingSubmit: String
    val wellbeingCancel: String
    val wellbeingAnswerAll: String
    val wellbeingThanks: String
    val tobaccoTitle: String
    val tobaccoHint: String
    val tobaccoNever: String
    val tobaccoFormer: String
    val tobaccoCurrent: String
    val tobaccoSmokeless: String
    val eduTitle: String
    val eduHint: String
    val eduEmpty: String
    val eduUnavailable: String
    val eduCached: String
    val eduRead: String
    val eduDone: String

    // ── Detected sessions review (Block 3.11) ──
    val detectedTitle: String
    val detectedHint: String
    val detectedConfirm: String
    val detectedReject: String
    val recentTitle: String
    val recentEmpty: String
    val srcStrap: String
    val srcManual: String
    val srcAuto: String
    val testStrapOn: String
    val testStrapWaiting: String
    val testStrapOff: String
    val dueTestsTitle: String
    val dueTestsHint: String
    val minutesShort: String
    val avgLabel: String
    val peakLabel: String
    val recoveryLabel: String

    // ── Automatic start when the strap is put on (Block 3.11) ──
    val ppgWeakHint: String
    val rhythmPatientTitle: String
    val rhythmPatientBody: String
    val everythingTitle: String
    val everythingHint: String
    val autoTitle: String
    val autoPairHint: String
    val autoOnHint: String
    val autoPairCta: String
    val autoPairFailed: String
    val autoExplain: String
    val autoForget: String

    val capTitle: String
    val capBody: String
    val capStart: String
    val capStop: String
    val capRecording: String
    val capEcgOn: String
    val capEcgWaiting: String
    val capWritten: String
    val capDropped: String
    val capStorageLow: String
    val capStorageStop: String
    val capNoPmd: String
    val capRecovered: String

    // ── My record: the encrypted phone archive (Block 3.5) ──
    val recTitle: String
    val recIntro: String
    val recEmpty: String
    val recWears: String
    val recBeats: String
    val recEvents: String
    val recStored: String
    val recUnreadable: String
    val recDelete: String
    val recDeleteConfirm: String
    val recDeleteBody: String
    val recDeleted: String
    val recCancel: String
    val recWhere: String

    // ── Consent for continuous capture (Block 3.9, PDPO) ──
    val consentTitle: String
    val consentWhat: String
    val consentWhere: String
    val consentHow: String
    val consentRights: String
    val consentNotDiagnostic: String
    val consentAgree: String
    val consentDecline: String
    val consentNeeded: String

    // ── Phoneless wear: the strap records on its own (Block 3.8b) ──
    val phTitle: String
    val phBody: String
    val phStart: String
    val phStop: String
    val phRecording: String
    val phIdle: String
    val phStored: String
    val phImport: String
    val phImporting: String
    val phImported: String
    val phNone: String
    val phNotReady: String
    val phSyncClock: String
    val phFirmware: String

    // ── Sync card honesty (Block 3.4b) ──
    val syncSummariesDone: String
    val syncRawNote: String
    val syncCheckRequests: String
    val strideNotCalibrated: String
}

private object EnStringsImpl : Strings {
    override val appName: String = "HridPindo"
    override val loading: String = "Loading…"
    override val save: String = "Save"
    override val cancel: String = "Cancel"
    override val retry: String = "Retry"
    override val signOut: String = "Sign out"
    override val somethingWrong: String = "Something went wrong"
    override val comingSoon: String = "Coming soon"
    override val email: String = "Email"
    override val password: String = "Password"
    override val fullName: String = "Full name"
    override val signIn: String = "Sign in"
    override val signUp: String = "Sign up"
    override val welcomeBack: String = "Welcome back"
    override val loginSubtitle: String = "Sign in to continue your recovery"
    override val signupSubtitle: String = "Create your patient account"
    override val noAccountQ: String = "Don't have an account?"
    override val haveAccountQ: String = "Already have an account?"
    override val forgotPassword: String = "Forgot password?"
    override val signingIn: String = "Signing in…"
    override val creatingAccount: String = "Creating account…"
    override val navDashboard: String = "Dashboard"
    override val navVitals: String = "Vitals"
    override val navExercise: String = "Exercise"
    override val navMedication: String = "Medication"
    override val navRecords: String = "Records"
    override val navChat: String = "AI Chat"
    override val navProfile: String = "Profile"
    override val hello: String = "Hello"
    override val riskProfile: String = "Risk profile"
    override val riskLow: String = "Low risk"
    override val riskModerate: String = "Moderate risk"
    override val riskHigh: String = "High risk"
    override val riskUnknown: String = "Not assessed"
    override val latestReadings: String = "Latest readings"
    override val noReadingsYet: String = "No readings yet"
    override val nextConsultation: String = "Next consultation"
    override val noUpcomingConsultation: String = "No upcoming consultation"
    override val notificationsTitle: String = "Messages from your doctor"
    override val notificationsNew: String = "{n} new"
    override val notificationsFrom: String = "From your doctor"
    override val notificationsMarkRead: String = "Mark read"
    override val heartRate: String = "Heart rate"
    override val bloodPressure: String = "Blood pressure"
    override val spo2: String = "SpO₂"
    override val weightLabel: String = "Weight"
    override val glucose: String = "Blood glucose"
    override val temperature: String = "Temperature"
    override val respRate: String = "Respiratory rate"
    override val hrv: String = "HRV"
    override val logVitals: String = "Log vitals"
    override val logVitalsTitle: String = "Log a reading"
    override val noVitalsYet: String = "No vitals logged yet"
    override val enterAtLeastOne: String = "Enter at least one reading."
    override val noExercises: String = "No exercises prescribed yet"
    override val target: String = "Target"
    override val minUnit: String = "min"
    override val logSession: String = "Log session"
    override val sessionTitle: String = "Log exercise session"
    override val durationMin: String = "Duration (min)"
    override val avgHr: String = "Average HR"
    override val maxHr: String = "Max HR"
    override val anySymptoms: String = "Any symptoms during exercise?"
    override val symChestPain: String = "Chest pain"
    override val symDizziness: String = "Dizziness"
    override val symPalpitations: String = "Palpitations"
    override val symSob: String = "Shortness of breath"
    override val targetHr: String = "Target HR"
    override val sessionLogged: String = "Session logged"
    override val noMedications: String = "No active medications"
    override val taken: String = "Taken"
    override val skip: String = "Skip"
    override val logged: String = "Logged"
    override val noRecords: String = "No records yet"
    override val parsed: String = "Parsed"
    override val notParsed: String = "Not parsed"
    override val parseWithAi: String = "Parse with AI"
    override val viewAiData: String = "View AI data"
    override val ocrReading: String = "Reading the document with AI…"
    override val ocrVitalsDetected: String = "Vitals detected"
    override val ocrNoVitals: String = "No vitals detected in this document."
    override val ocrLabValues: String = "Lab values"
    override val ocrMedications: String = "Medications"
    override val ocrDiagnosis: String = "Diagnosis"
    override val ocrFindings: String = "Findings"
    override val ocrRecommendations: String = "Recommendations"
    override val medsReviewNote: String = "Medications are not added automatically. Review them with your doctor."
    override val approveApply: String = "Approve & apply"
    override val approveAgain: String = "Apply again"
    override val approving: String = "Applying…"
    override val approveHint: String = "Applies the checked vitals and detected lab values to your records."
    override val approvedTag: String = "Approved"
    override val approvedByDoctor: String = "Approved & applied by the doctor"
    override val approvedByPatient: String = "Approved & applied by you"
    override val addedVitalsLabs: String = "Added vitals and lab results."
    override val addedVitals: String = "Added vitals."
    override val addedLabs: String = "Added lab results."
    override val approvedNoData: String = "Approved. No structured values to add."
    override val closeLabel: String = "Close"
    override val uploadComingSoon: String = "Uploading from the app is coming soon"
    override val account: String = "Account"
    override val ageLabel: String = "Age"
    override val genderLabel: String = "Gender"
    override val diagnosis: String = "Diagnosis"
    override val cardiacEvent: String = "Cardiac event"
    override val restingHr: String = "Resting HR"
    override val peakHr: String = "Peak HR"
    override val chatDisclaimer: String = "AI assistant. Not a substitute for your doctor. In an emergency, contact your cardiologist or emergency services."
    override val chatPoweredBy: String = "Powered by Google Gemini"
    override val chatEmpty: String = "Ask about your vitals, medications, test results, or exercise plan, or ask to see a trend as a chart."
    override val chatHint: String = "Type a message…"
    override val send: String = "Send"
    override val continueWithGoogle: String = "Continue with Google"
    override val measureHr: String = "Measure heart rate"
    override val measureWithCamera: String = "Measure with camera"
    override val ppgGuide: String = "Cover the rear camera and flash with your fingertip. Sit still and breathe normally."
    override val start: String = "Start"
    override val measuring: String = "Measuring…"
    override val analyzing: String = "Analyzing…"
    override val signalQuality: String = "Signal quality"
    override val wellnessHr: String = "Wellness estimate, not a medical device."
    override val saveToVitals: String = "Save to vitals"
    override val measureAgain: String = "Measure again"
    override val cameraNeeded: String = "Camera permission is needed to measure heart rate."
    override val grantPermission: String = "Grant camera permission"
    override val savedLabel: String = "Saved"
    override val poorSignal: String = "Couldn't read a clean pulse. Keep your fingertip still over the camera and flash, then try again."
    override val signalGood: String = "Good signal. Keep your finger still"
    override val signalWeak: String = "No signal. Cover the MAIN rear camera AND its flash with your fingertip"
    override val cameraView: String = "What the camera sees"
    override val livePulse: String = "Live pulse"
    override val lowConfidence: String = "Low confidence. Please confirm or adjust the reading below."
    override val walkTests: String = "Walk test"
    override val sixMinWalk: String = "6-minute walk"
    override val twoMinWalk: String = "2-minute walk"
    override val calibrate: String = "Calibrate step length"
    override val calibrateDesc: String = "Walk a measured distance once so we can estimate walk distance from your steps. Walk at your normal comfortable pace, the same way you would walk the test itself. If you walk slower or faster than usual, every later distance will be wrong."
    override val courseLengthM: String = "Course length (m)"
    override val startCalibration: String = "Start calibration walk"
    override val stepLength: String = "Step length"
    override val notCalibrated: String = "Not calibrated. Tests show step count only."
    override val stopBtn: String = "Stop"
    override val distance: String = "Distance"
    override val stepsLabel: String = "Steps"
    override val walkGuide: String = "Keep the phone with you and walk at your own steady pace."
    override val walkWellness: String = "Wellness estimate. Distance is steps × your calibrated step length, not GPS."
    override val saveToRecord: String = "Save to record"
    override val activityPermNeeded: String = "Physical-activity permission is needed to count steps."
    override val needCalibration: String = "Calibrate first to estimate distance."
    override val stepCounterUnavailable: String = "This device has no step counter."
    override val done: String = "Done"
    override val passiveWalkTitle: String = "Passive walk monitor"
    override val passiveWalkDesc: String = "Reads your phone's step history (via Health Connect) and finds your best 6 minutes of walking each day. No need to start a test. This is a passive wellness estimate, not the supervised 6-minute walk test."
    override val passiveBestToday: String = "Best 6-minute stretch today"
    override val passiveNoneYet: String = "No sustained walking detected yet today."
    override val passiveConnect: String = "Connect Health Connect"
    override val passiveUnavailable: String = "Install Health Connect to enable passive monitoring."
    override val movementTests: String = "Movement tests"
    override val movementWellness: String = "Wellness estimate, not a diagnostic test."
    override val stsTitle: String = "Sit-to-stand (5×)"
    override val tugTitle: String = "Timed up & go"
    override val gaitTitle: String = "Gait speed"
    override val stsDesc: String = "Stand up and sit down five times as fast as is safe."
    override val tugDesc: String = "Stand, walk 3 m, turn, come back, and sit."
    override val gaitDesc: String = "Walk a measured distance at your usual pace."
    override val chooseMethod: String = "How would you like to measure?"
    override val methodCamera: String = "Camera (body position)"
    override val methodMotion: String = "Phone on chest (motion)"
    override val methodManual: String = "Count myself"
    override val poseConsentTitle: String = "Use the camera for this?"
    override val poseConsentBody: String = "The front camera detects your body position on this phone only. We keep just the joint angles needed to count your movement. Never a photo or video, and nothing leaves your phone. This is optional."
    override val poseConsentPdpo: String = "You can change this anytime. (PDPO consent)"
    override val poseConsentAgree: String = "I agree, use camera"
    override val poseConsentDecline: String = "Not now"
    override val frameGuide: String = "Stand the phone upright 2-3 m away, side-on, so your hips, knees and ankles are all in view."
    override val inFrameLabel: String = "In frame ✓"
    override val stepIntoView: String = "Step fully into view"
    override val kneeAngleLabel: String = "Knee angle"
    override val standsLabel: String = "Stands"
    override val holdChestGuide: String = "Hold the phone flat to your chest with both hands. Stand up and sit down fully."
    override val manualStsGuide: String = "Tap Start, do five full stands at a safe pace, then tap Stop."
    override val tugGuide: String = "Tap Start as you begin, Stop when you sit back down."
    override val gaitGuide: String = "Tap Start at the first mark, Stop at the end of the measured distance."
    override val distanceMeters: String = "Distance (m)"
    override val timeLabel: String = "Time"
    override val gaitSpeedLabel: String = "Gait speed"
    override val confirmAdjust: String = "Confirm or adjust the value, then save."
    override val again: String = "Again"
    override val switchCamera: String = "Switch camera"
    override val cameraFrontLabel: String = "Front camera"
    override val cameraBackLabel: String = "Back camera"
    override val studyMode: String = "Study mode (validation)"
    override val studyModeDesc: String = "Shows a reference-entry field after each test and the validation results screen. For the validation study, not for everyday use."
    override val openValidation: String = "Validation results"
    override val validationTitle: String = "Validation"
    override val validationIntro: String = "Phone vs reference agreement, per test and method. Wellness-grade benchmarking."
    override val refPulseLabel: String = "Reference pulse (bpm), 60 s manual count"
    override val refDistanceLabel: String = "Reference distance (m), taped course"
    override val refSecondsLabel: String = "Reference time (s), partner stopwatch"
    override val refOptionalHint: String = "Optional. Leave blank if no reference was measured."
    override val pairsLabel: String = "pairs"
    override val subjectsLabel: String = "subjects"
    override val biasLabel: String = "Bias"
    override val loaLabel: String = "95% LoA"
    override val iccLabel: String = "ICC(2,1)"
    override val maeLabel: String = "MAE"
    override val rmseLabel: String = "RMSE"
    override val mapeLabel: String = "MAPE"
    override val mcidLabel: String = "MCID"
    override val mcidPendingNote: String = "MCID defaults are cited proposals, editable, pending clinician sign-off."
    override val verdictFit: String = "LoA within MCID, fit for tracking change"
    override val verdictNotFit: String = "LoA wider than MCID, flags large changes only"
    override val verdictNoMcid: String = "No MCID set, no verdict"
    override val notEnoughPairs: String = "Needs at least 3 pairs"
    override val exportCsv: String = "Export CSV"
    override val noPairsYet: String = "No validation pairs yet. Turn on Study mode, run a test, and enter the reference measurement before saving."
    override val resultsSavedLabel: String = "saved results"
    override val appearance: String = "Color theme"
    override val vitalsCurrent: String = "Current"
    override val vitalsHistory: String = "History"
    override val speakResponses: String = "Speak responses"
    override val voiceUnavailable: String = "Voice input is not available on this device."
    override val uploadDoc: String = "Upload document"
    override val uploadingLabel: String = "Uploading…"
    override val uploadFailed: String = "Upload failed."
    override val joinVideoCall: String = "Join video call"
    override val videoConnecting: String = "Connecting…"
    override val videoWaiting: String = "Waiting for your doctor to join…"
    override val endCall: String = "End call"
    override val videoPermNeeded: String = "Camera and microphone permissions are needed for video calls."
    override val authEnterCredentials: String = "Enter your email and password."
    override val authFillAll: String = "Fill in your name, email, and password."
    override val authPasswordShort: String = "Password must be at least 6 characters."
    override val authAccountCreated: String = "Account created. If email confirmation is required, check your inbox, then sign in."
    override val unusualValueWarn: String = "This looks unusual. Please check, then tap again to save:"
    override val saveAnyway: String = "Save anyway"
    override val deviceTitle: String = "Heart-rate strap"
    override val deviceIntro: String = "Connect a Bluetooth chest strap (e.g. Polar H10) for ECG-grade heart rate during rest and exercise."
    override val btPermNeeded: String = "Bluetooth permission is needed to find and connect your strap."
    override val btGrant: String = "Allow Bluetooth"
    override val btOff: String = "Bluetooth is turned off. Please turn it on in your phone settings."
    override val scan: String = "Scan for straps"
    override val scanningLabel: String = "Scanning…"
    override val noStrapsFound: String = "No straps found yet. Wear the strap (moisten the electrodes) and keep it near the phone."
    override val connect: String = "Connect"
    override val disconnect: String = "Disconnect"
    override val forgetDevice: String = "Forget this strap"
    override val stateConnected: String = "Connected"
    override val stateConnecting: String = "Connecting…"
    override val stateReconnecting: String = "Reconnecting…"
    override val stateDisconnected: String = "Not connected"
    override val batteryLabel: String = "Strap battery"
    override val strapContactLost: String = "No skin contact. Adjust the strap."
    override val strapWearHint: String = "Wear the strap snugly on the chest and moisten the electrode pads for a good signal."
    override val liveHr: String = "Live heart rate"
    override val bpmUnit: String = "bpm"
    override val strapRestingTitle: String = "Resting heart rate (strap)"
    override val strapRestingDesc: String = "Sit quietly. The strap will average 60 seconds and save the reading to your vitals."
    override val strapRestingStart: String = "Record 60-second resting HR"
    override val strapRestingRunning: String = "Measuring, sit still…"
    override val strapRestingSaved: String = "Resting heart rate saved."
    override val strapNeeded: String = "Connect your heart-rate strap first."
    override val openDeviceManager: String = "Open strap manager"
    override val hrLiveTitle: String = "Live session (strap)"
    override val hrLiveDesc: String = "Exercise with live heart rate from your chest strap. Your target zone is shown when your doctor has prescribed one."
    override val pickExercise: String = "Prescribed exercise"
    override val freeSession: String = "Free session (no prescription)"
    override val targetZone: String = "Target zone"
    override val noTargetZone: String = "No target zone prescribed"
    override val startSession: String = "Start session"
    override val stopSession: String = "Stop"
    override val elapsed: String = "Elapsed"
    override val zoneBelow: String = "Below zone"
    override val zoneIn: String = "In zone"
    override val zoneAbove: String = "Above zone"
    override val inZoneTime: String = "Time in zone"
    override val recoveryTitle: String = "Recovery check"
    override val recoveryDesc: String = "Sit and rest. After 60 seconds we record how far your heart rate has come down (a wellness number, not a diagnosis)."
    override val recoverySkip: String = "Skip recovery"
    override val hrrLabel: String = "1-minute heart-rate recovery"
    override val logRehabSession: String = "Log rehab session"
    override val strapSessionSaved: String = "Session saved."
    override val studyCaptureTitle: String = "Research session"
    override val studyCaptureIntro: String = "Records phone signals (camera pulse, motion, steps) together with the chest strap on one timeline: seated rest → 6-minute walk → seated recovery. Exports de-identified CSV files for the study."
    override val subjectCode: String = "Subject code"
    override val cohortLabel: String = "Cohort"
    override val cohortHealthy: String = "Healthy"
    override val cohortCardiac: String = "Cardiac"
    override val sexLabel: String = "Sex"
    override val sexM: String = "Male"
    override val sexF: String = "Female"
    override val fitzpatrickLabel: String = "Fitzpatrick skin type (I-VI)"
    override val betaBlockerLabel: String = "Takes a beta-blocker / rate-limiting medicine"
    override val restingHrOptional: String = "Resting HR (optional)"
    override val phaseDurations: String = "Phase durations (minutes)"
    override val restMinLabel: String = "Rest"
    override val walkMinLabel: String = "Walk"
    override val recoveryMinLabel: String = "Recovery"
    override val beginStudySession: String = "Begin session"
    override val phaseRest: String = "Seated rest"
    override val phaseWalk: String = "6-minute walk"
    override val phaseRecovery: String = "Seated recovery"
    override val phaseDone: String = "Done"
    override val nextPhase: String = "Next phase"
    override val tapMarker: String = "Marker"
    override val fingerOnCamera: String = "Place your fingertip fully over the rear camera and flash."
    override val pocketPhone: String = "Put the phone in your pocket and walk. It keeps recording."
    override val studySaved: String = "Session files saved."
    override val sessionFiles: String = "Session files"
    override val shareFiles: String = "Share"
    override val deleteFile: String = "Delete"
    override val gridRowsLabel: String = "rows"
    override val subjectCodeRequired: String = "Enter a subject code first."
    override val studyStrapFirst: String = "Connect the chest strap before starting."
    override val researchSessionEntry: String = "Research session (strap + phone)"
    override val batteryOptTitle: String = "Keep recording in the background"
    override val batteryOptBody: String = "Some phones pause Bluetooth recording when the screen is off. Allow HridPindo to ignore battery optimisation so a live session keeps recording with the phone pocketed."
    override val batteryOptBtn: String = "Allow background use"
    override val syncTitle: String = "Cloud sync"
    override val syncWaiting: String = "Waiting to upload"
    override val syncAllDone: String = "All strap data is synced."
    override val syncNow: String = "Sync now"
    override val syncSessionsWord: String = "sessions"
    override val syncSamplesWord: String = "samples"
    override val getReady: String = "Get ready, sit down…"
    override val assignedTestsTitle: String = "Tests from your doctor"
    override val assignedTestsHint: String = "Do these with Walk test / Movement tests below, or at your clinic visit."
    override val hcPrivacyTitle: String = "Health Connect & your privacy"
    override val hcPrivacyBody: String = "HridPindo reads only your step-count history from Health Connect, on this device, to estimate your best 6-minute walk of the day. Step totals are stored with your HridPindo records for you and your care team. No other health data is read, and you can revoke access any time in Health Connect settings."

    // email verification (2026-07-24)
    override val verifyEmailTitle: String = "Verify your email"
    override val verifyEmailSubtitle: String = "We sent a 6-digit code to"
    override val verificationCode: String = "6-digit code"
    override val verifyAndContinue: String = "Verify & continue"
    override val verifying: String = "Verifying…"
    override val resendCode: String = "Didn't get it? Resend code"
    override val codeResent: String = "Code resent. Check your inbox."
    override val codeHint: String = "The code can take a minute to arrive. Check your spam folder too."
    override val authCodeInvalid: String = "Enter the 6-digit code from your email."
    override val authEmailNotConfirmed: String = "Your email isn't verified yet. We've sent you a new code."
    override val authBack: String = "← Back"
    override val authEmailRateLimited: String = "Too many verification emails were requested. Wait a few minutes, then tap Resend."
    override val syncFailed: String = "Last upload failed"
    override val syncRetryHint: String = "Your data is safe on this phone and will upload automatically once the connection works."

    override val wellbeingTitle: String = "Wellbeing"
    override val wellbeingCheckTitle: String = "How you have been feeling"
    override val wellbeingCheckHint: String = "A few short questions. Your answers go to your doctor and to nobody else."
    override val wellbeingMood: String = "Mood"
    override val wellbeingWorry: String = "Worry"
    override val wellbeingRecall: String = "Over the last 2 weeks, how often have you been bothered by any of the following?"
    override val wellbeingSubmit: String = "Send to my doctor"
    override val wellbeingCancel: String = "Not now"
    override val wellbeingAnswerAll: String = "Please answer every question."
    override val wellbeingThanks: String = "Thank you. Your doctor will see this."
    override val tobaccoTitle: String = "Tobacco"
    override val tobaccoHint: String = "Stopping is the single most helpful thing you can do for your heart. There is no judgement here. An honest answer helps your doctor help you."
    override val tobaccoNever: String = "I have never used tobacco"
    override val tobaccoFormer: String = "I used to, but I have stopped"
    override val tobaccoCurrent: String = "I use tobacco now"
    override val tobaccoSmokeless: String = "I also use zarda, gul or sadapata"
    override val eduTitle: String = "Learn about your heart"
    override val eduHint: String = "Short readings from your care team."
    override val eduEmpty: String = "Nothing to read yet."
    override val eduUnavailable: String = "Could not load the readings just now. Check your connection and try again."
    override val eduCached: String = "Showing a saved copy. There may be newer readings."
    override val eduRead: String = "Read"
    override val eduDone: String = "I have read this"

    override val detectedTitle: String = "Activity we noticed"
    override val detectedHint: String = "Your strap recorded these while you were moving. Was this your rehab exercise?"
    override val detectedConfirm: String = "Yes, that was my exercise"
    override val detectedReject: String = "No, that was something else"
    override val recentTitle: String = "Your recent exercise"
    override val recentEmpty: String = "Sessions you log or confirm will appear here."
    override val srcStrap: String = "chest strap"
    override val srcManual: String = "logged by you"
    override val srcAuto: String = "detected automatically"
    override val testStrapOn: String = "Chest strap connected. Your heart rate will be recorded with this test."
    override val testStrapWaiting: String = "Chest strap connecting."
    override val testStrapOff: String = "No chest strap. Connect one first if you want your heart rate recorded too."
    override val dueTestsTitle: String = "Tests your doctor asked for"
    override val dueTestsHint: String = "Tap one to do it now."
    override val minutesShort: String = "min"
    override val avgLabel: String = "avg"
    override val peakLabel: String = "peak"
    override val recoveryLabel: String = "recovery"

    override val ppgWeakHint: String = "No pulse detected. Cover the camera lens and the flash fully with your fingertip, and hold still."
    override val rhythmPatientTitle: String = "Please speak to your doctor"
    override val rhythmPatientBody: String = "One of your recent recordings has something your doctor should look at. This is not an emergency and it does not mean anything is wrong, but please contact them when you can. If you feel unwell, follow the warning-symptoms advice."
    override val everythingTitle: String = "Record everything"
    override val everythingHint: String = "Captures the full ECG rather than short samples. More detail for your doctor, but it uses noticeably more battery and storage."
    override val autoTitle: String = "Start on its own"
    override val autoPairHint: String = "Let your phone notice the strap by itself, so you only have to put it on."
    override val autoOnHint: String = "Your phone is watching for this strap."
    override val autoPairCta: String = "Pair with my phone"
    override val autoPairFailed: String = "Could not pair. Make sure the strap is on and nearby."
    override val autoExplain: String = "When you put the strap on, recording starts by itself. When you take it off, it stops and saves. You do not have to open the app."
    override val autoForget: String = "Stop doing this automatically"

    override val capTitle: String = "Continuous recording"
    override val capBody: String = "Records heart rate, beat-to-beat intervals and movement for the whole wear, with short ECG samples through the day. Everything stays on this phone until you sync."
    override val capStart: String = "Start recording"
    override val capStop: String = "Stop recording"
    override val capRecording: String = "Recording"
    override val capEcgOn: String = "ECG sample in progress"
    override val capEcgWaiting: String = "Next ECG sample scheduled"
    override val capWritten: String = "written"
    override val capDropped: String = "samples dropped (phone was busy)"
    override val capStorageLow: String = "Storage is getting low. Free some space soon so recording can continue."
    override val capStorageStop: String = "Not enough free space to record. Free some space and try again."
    override val capNoPmd: String = "This strap does not provide raw ECG. Heart rate recording still works."
    override val capRecovered: String = "Recovered an interrupted recording from last time."

    override val recTitle: String = "My recordings"
    override val recIntro: String = "Your heart-rate recordings are kept on this phone, encrypted, for six months. You can delete them at any time."
    override val recEmpty: String = "No recordings stored on this phone yet."
    override val recWears: String = "recordings"
    override val recBeats: String = "heartbeats"
    override val recEvents: String = "moments flagged for your doctor to review"
    override val recStored: String = "stored on this phone"
    override val recUnreadable: String = "This recording can no longer be opened on this phone (the security key changed, usually after a screen-lock change). You can delete it."
    override val recDelete: String = "Delete all my recordings"
    override val recDeleteConfirm: String = "Delete everything?"
    override val recDeleteBody: String = "This removes every recording stored on this phone. Summaries your doctor has already received are not affected. This cannot be undone."
    override val recDeleted: String = "Your recordings have been deleted from this phone."
    override val recCancel: String = "Cancel"
    override val recWhere: String = "What is kept where: this phone holds your full beat-to-beat record for six months. Your care team receives summaries. Full raw signal stays on your phone unless your doctor asks for a specific moment."

    override val consentTitle: String = "Before we start recording"
    override val consentWhat: String = "What is recorded: your heart rate and the exact time between heartbeats, continuously while you wear the strap; your movement; and short samples of your heart's electrical signal (ECG) taken through the day."
    override val consentWhere: String = "Where it is kept: the full record stays on this phone, encrypted, for six months. Your care team receives summaries and the moments flagged for review. The complete raw signal is only sent if your doctor asks for a specific moment (this may use your mobile data) and the clinic deletes raw signal after seven days."
    override val consentHow: String = "How long: summaries stay in your medical record. The detailed record on this phone is deleted automatically after six months."
    override val consentRights: String = "Your choices: you can stop recording at any time, delete everything on this phone in one tap, and withdraw this permission whenever you want. Withdrawing does not affect care you have already received."
    override val consentNotDiagnostic: String = "This is monitoring for your rehabilitation, not a diagnostic test. The app measures and describes; it does not tell you what your heart rhythm means. Only your doctor can do that."
    override val consentAgree: String = "I understand, start recording"
    override val consentDecline: String = "Not now"
    override val consentNeeded: String = "Recording needs your permission first."

    override val phTitle: String = "Record without your phone"
    override val phBody: String = "The strap can record your heartbeat on its own, so you can leave your phone behind. It stores the time between beats. Enough for your heart-rate trends and variability, but no ECG and no movement. Bring the strap back in range afterwards to bring the recording across."
    override val phStart: String = "Start recording on the strap"
    override val phStop: String = "Stop the strap's recording"
    override val phRecording: String = "The strap is recording on its own"
    override val phIdle: String = "The strap is not recording"
    override val phStored: String = "Waiting on the strap"
    override val phImport: String = "Bring it across"
    override val phImporting: String = "Bringing the recording across…"
    override val phImported: String = "Recording brought across and added to your record."
    override val phNone: String = "Nothing stored on the strap."
    override val phNotReady: String = "Connect the strap first. This needs a live connection to set up."
    override val phSyncClock: String = "Set the strap's clock"
    override val phFirmware: String = "Strap firmware"

    override val syncSummariesDone: String = "Summaries are synced with your care team."
    override val syncRawNote: String = "Full recordings stay on this phone. They are only sent if your doctor asks for a specific moment. This happens automatically. You do not need to do anything."
    override val syncCheckRequests: String = "Sync now"
    override val strideNotCalibrated: String = "Do the stride-calibration walk first. Without it this test only counts steps, which can't be compared with a distance in metres."
}

private object BnStringsImpl : Strings {
    override val appName: String = "HridPindo"
    override val loading: String = "লোড হচ্ছে…"
    override val save: String = "সংরক্ষণ করুন"
    override val cancel: String = "বাতিল"
    override val retry: String = "আবার চেষ্টা করুন"
    override val signOut: String = "সাইন আউট"
    override val somethingWrong: String = "কিছু একটা সমস্যা হয়েছে"
    override val comingSoon: String = "শীঘ্রই আসছে"
    override val email: String = "ইমেইল"
    override val password: String = "পাসওয়ার্ড"
    override val fullName: String = "পূর্ণ নাম"
    override val signIn: String = "সাইন ইন"
    override val signUp: String = "সাইন আপ"
    override val welcomeBack: String = "আবার স্বাগতম"
    override val loginSubtitle: String = "আপনার পুনর্বাসন চালিয়ে যেতে সাইন ইন করুন"
    override val signupSubtitle: String = "আপনার রোগীর অ্যাকাউন্ট তৈরি করুন"
    override val noAccountQ: String = "অ্যাকাউন্ট নেই?"
    override val haveAccountQ: String = "ইতিমধ্যে অ্যাকাউন্ট আছে?"
    override val forgotPassword: String = "পাসওয়ার্ড ভুলে গেছেন?"
    override val signingIn: String = "সাইন ইন হচ্ছে…"
    override val creatingAccount: String = "অ্যাকাউন্ট তৈরি হচ্ছে…"
    override val navDashboard: String = "ড্যাশবোর্ড"
    override val navVitals: String = "ভাইটালস"
    override val navExercise: String = "ব্যায়াম"
    override val navMedication: String = "ওষুধ"
    override val navRecords: String = "রেকর্ড"
    override val navChat: String = "এআই চ্যাট"
    override val navProfile: String = "প্রোফাইল"
    override val hello: String = "হ্যালো"
    override val riskProfile: String = "ঝুঁকির প্রোফাইল"
    override val riskLow: String = "নিম্ন ঝুঁকি"
    override val riskModerate: String = "মাঝারি ঝুঁকি"
    override val riskHigh: String = "উচ্চ ঝুঁকি"
    override val riskUnknown: String = "মূল্যায়ন হয়নি"
    override val latestReadings: String = "সর্বশেষ রিডিং"
    override val noReadingsYet: String = "এখনো কোনো রিডিং নেই"
    override val nextConsultation: String = "পরবর্তী পরামর্শ"
    override val noUpcomingConsultation: String = "আসন্ন কোনো পরামর্শ নেই"
    override val notificationsTitle: String = "আপনার ডাক্তারের বার্তা"
    override val notificationsNew: String = "{n}টি নতুন"
    override val notificationsFrom: String = "আপনার ডাক্তারের পক্ষ থেকে"
    override val notificationsMarkRead: String = "পঠিত হিসেবে চিহ্নিত করুন"
    override val heartRate: String = "হার্ট রেট"
    override val bloodPressure: String = "রক্তচাপ"
    override val spo2: String = "অক্সিজেন (SpO₂)"
    override val weightLabel: String = "ওজন"
    override val glucose: String = "রক্তে গ্লুকোজ"
    override val temperature: String = "তাপমাত্রা"
    override val respRate: String = "শ্বাসহার"
    override val hrv: String = "এইচআরভি"
    override val logVitals: String = "ভাইটাল লগ করুন"
    override val logVitalsTitle: String = "রিডিং লগ করুন"
    override val noVitalsYet: String = "এখনো কোনো ভাইটাল লগ করা হয়নি"
    override val enterAtLeastOne: String = "অন্তত একটি রিডিং দিন।"
    override val noExercises: String = "এখনো কোনো ব্যায়াম নির্ধারণ করা হয়নি"
    override val target: String = "লক্ষ্য"
    override val minUnit: String = "মিনিট"
    override val logSession: String = "সেশন লগ করুন"
    override val sessionTitle: String = "ব্যায়াম সেশন লগ করুন"
    override val durationMin: String = "সময়কাল (মিনিট)"
    override val avgHr: String = "গড় হার্ট রেট"
    override val maxHr: String = "সর্বোচ্চ হার্ট রেট"
    override val anySymptoms: String = "ব্যায়ামের সময় কোনো উপসর্গ?"
    override val symChestPain: String = "বুকে ব্যথা"
    override val symDizziness: String = "মাথা ঘোরা"
    override val symPalpitations: String = "ধড়ফড়ানি"
    override val symSob: String = "শ্বাসকষ্ট"
    override val targetHr: String = "লক্ষ্য হার্ট রেট"
    override val sessionLogged: String = "সেশন লগ হয়েছে"
    override val noMedications: String = "কোনো সক্রিয় ওষুধ নেই"
    override val taken: String = "নিয়েছি"
    override val skip: String = "বাদ"
    override val logged: String = "লগ হয়েছে"
    override val noRecords: String = "এখনো কোনো রেকর্ড নেই"
    override val parsed: String = "পার্স করা"
    override val notParsed: String = "পার্স হয়নি"
    override val parseWithAi: String = "AI দিয়ে পার্স করুন"
    override val viewAiData: String = "AI ডেটা দেখুন"
    override val ocrReading: String = "AI দিয়ে নথি পড়া হচ্ছে…"
    override val ocrVitalsDetected: String = "শনাক্ত হওয়া ভাইটাল"
    override val ocrNoVitals: String = "এই নথিতে কোনো ভাইটাল পাওয়া যায়নি।"
    override val ocrLabValues: String = "ল্যাব মান"
    override val ocrMedications: String = "ওষুধ"
    override val ocrDiagnosis: String = "রোগ নির্ণয়"
    override val ocrFindings: String = "ফলাফল"
    override val ocrRecommendations: String = "সুপারিশ"
    override val medsReviewNote: String = "ওষুধ স্বয়ংক্রিয়ভাবে যোগ হয় না। আপনার ডাক্তারের সাথে পর্যালোচনা করুন।"
    override val approveApply: String = "অনুমোদন ও প্রয়োগ"
    override val approveAgain: String = "আবার প্রয়োগ করুন"
    override val approving: String = "প্রয়োগ হচ্ছে…"
    override val approveHint: String = "নির্বাচিত ভাইটাল ও শনাক্ত হওয়া ল্যাব মান আপনার রেকর্ডে যোগ করা হবে।"
    override val approvedTag: String = "অনুমোদিত"
    override val approvedByDoctor: String = "ডাক্তার অনুমোদন ও প্রয়োগ করেছেন"
    override val approvedByPatient: String = "আপনি অনুমোদন ও প্রয়োগ করেছেন"
    override val addedVitalsLabs: String = "ভাইটাল ও ল্যাব ফলাফল যোগ করা হয়েছে।"
    override val addedVitals: String = "ভাইটাল যোগ করা হয়েছে।"
    override val addedLabs: String = "ল্যাব ফলাফল যোগ করা হয়েছে।"
    override val approvedNoData: String = "অনুমোদিত। যোগ করার মতো কাঠামোবদ্ধ মান নেই।"
    override val closeLabel: String = "বন্ধ করুন"
    override val uploadComingSoon: String = "অ্যাপ থেকে আপলোড শীঘ্রই আসছে"
    override val account: String = "অ্যাকাউন্ট"
    override val ageLabel: String = "বয়স"
    override val genderLabel: String = "লিঙ্গ"
    override val diagnosis: String = "রোগ নির্ণয়"
    override val cardiacEvent: String = "হৃদরোগের ঘটনা"
    override val restingHr: String = "বিশ্রামের হার্ট রেট"
    override val peakHr: String = "সর্বোচ্চ হার্ট রেট"
    override val chatDisclaimer: String = "এআই সহকারী। এটি আপনার ডাক্তারের বিকল্প নয়। জরুরি অবস্থায় আপনার কার্ডিওলজিস্ট বা জরুরি সেবায় যোগাযোগ করুন।"
    override val chatPoweredBy: String = "Google Gemini দ্বারা চালিত"
    override val chatEmpty: String = "আপনার ভাইটাল, ওষুধ, পরীক্ষার ফলাফল বা ব্যায়াম পরিকল্পনা নিয়ে প্রশ্ন করুন। অথবা কোনো ট্রেন্ড চার্ট আকারে দেখতে চান।"
    override val chatHint: String = "একটি বার্তা লিখুন…"
    override val send: String = "পাঠান"
    override val continueWithGoogle: String = "গুগল দিয়ে চালিয়ে যান"
    override val measureHr: String = "হার্ট রেট মাপুন"
    override val measureWithCamera: String = "ক্যামেরা দিয়ে মাপুন"
    override val ppgGuide: String = "পিছনের ক্যামেরা ও ফ্ল্যাশ আঙুলের ডগা দিয়ে ঢেকে রাখুন। স্থির হয়ে বসে স্বাভাবিকভাবে শ্বাস নিন।"
    override val start: String = "শুরু"
    override val measuring: String = "মাপা হচ্ছে…"
    override val analyzing: String = "বিশ্লেষণ করা হচ্ছে…"
    override val signalQuality: String = "সিগন্যালের মান"
    override val wellnessHr: String = "ওয়েলনেস অনুমান। এটি কোনো চিকিৎসা যন্ত্র নয়।"
    override val saveToVitals: String = "ভাইটালে সংরক্ষণ করুন"
    override val measureAgain: String = "আবার মাপুন"
    override val cameraNeeded: String = "হার্ট রেট মাপতে ক্যামেরার অনুমতি প্রয়োজন।"
    override val grantPermission: String = "ক্যামেরার অনুমতি দিন"
    override val savedLabel: String = "সংরক্ষিত"
    override val poorSignal: String = "পরিষ্কার পালস পাওয়া যায়নি। আঙুলের ডগা ক্যামেরা ও ফ্ল্যাশের উপর স্থির রেখে আবার চেষ্টা করুন।"
    override val signalGood: String = "ভালো সিগন্যাল, আঙুল স্থির রাখুন"
    override val signalWeak: String = "সিগন্যাল নেই। মূল পিছনের ক্যামেরা ও তার ফ্ল্যাশ আঙুল দিয়ে ঢাকুন"
    override val cameraView: String = "ক্যামেরা যা দেখছে"
    override val livePulse: String = "লাইভ পালস"
    override val lowConfidence: String = "কম নিশ্চয়তা। নিচে রিডিংটি নিশ্চিত করুন বা প্রয়োজনে সংশোধন করুন।"
    override val walkTests: String = "হাঁটার পরীক্ষা"
    override val sixMinWalk: String = "৬-মিনিট হাঁটা"
    override val twoMinWalk: String = "২-মিনিট হাঁটা"
    override val calibrate: String = "পদক্ষেপের দৈর্ঘ্য ক্যালিব্রেট করুন"
    override val calibrateDesc: String = "একবার মাপা দূরত্ব হাঁটুন যাতে আপনার পদক্ষেপ থেকে দূরত্ব অনুমান করা যায়। আপনার স্বাভাবিক আরামদায়ক গতিতে হাঁটুন, ঠিক যেভাবে আপনি পরীক্ষাটি করবেন। স্বাভাবিকের চেয়ে ধীরে বা দ্রুত হাঁটলে পরে সব দূরত্ব ভুল আসবে।"
    override val courseLengthM: String = "পথের দৈর্ঘ্য (মি)"
    override val startCalibration: String = "ক্যালিব্রেশন হাঁটা শুরু করুন"
    override val stepLength: String = "পদক্ষেপের দৈর্ঘ্য"
    override val notCalibrated: String = "ক্যালিব্রেট করা হয়নি। শুধু পদক্ষেপ সংখ্যা দেখানো হবে।"
    override val stopBtn: String = "থামুন"
    override val distance: String = "দূরত্ব"
    override val stepsLabel: String = "পদক্ষেপ"
    override val walkGuide: String = "ফোনটি সঙ্গে রেখে নিজের স্বাভাবিক গতিতে হাঁটুন।"
    override val walkWellness: String = "ওয়েলনেস অনুমান। দূরত্ব = পদক্ষেপ × আপনার ক্যালিব্রেটেড পদক্ষেপ দৈর্ঘ্য, GPS নয়।"
    override val saveToRecord: String = "রেকর্ডে সংরক্ষণ করুন"
    override val activityPermNeeded: String = "পদক্ষেপ গণনার জন্য শারীরিক-কার্যকলাপের অনুমতি প্রয়োজন।"
    override val needCalibration: String = "দূরত্ব অনুমান করতে আগে ক্যালিব্রেট করুন।"
    override val stepCounterUnavailable: String = "এই ডিভাইসে পদক্ষেপ গণনাকারী নেই।"
    override val done: String = "সম্পন্ন"
    override val passiveWalkTitle: String = "প্যাসিভ হাঁটা মনিটর"
    override val passiveWalkDesc: String = "আপনার ফোনের পদক্ষেপের ইতিহাস (Health Connect-এর মাধ্যমে) পড়ে প্রতিদিন আপনার সবচেয়ে ভালো ৬ মিনিটের হাঁটা খুঁজে বের করে। কোনো পরীক্ষা শুরু করার দরকার নেই। এটি একটি প্যাসিভ ওয়েলনেস অনুমান, তত্ত্বাবধানে করা ৬-মিনিট হাঁটার পরীক্ষা নয়।"
    override val passiveBestToday: String = "আজকের সেরা ৬-মিনিটের পর্ব"
    override val passiveNoneYet: String = "আজ এখনও ধারাবাহিক হাঁটা শনাক্ত হয়নি।"
    override val passiveConnect: String = "Health Connect সংযুক্ত করুন"
    override val passiveUnavailable: String = "প্যাসিভ মনিটরিং চালু করতে Health Connect ইনস্টল করুন।"
    override val movementTests: String = "চলাফেরার পরীক্ষা"
    override val movementWellness: String = "ওয়েলনেস অনুমান। এটি কোনো ডায়াগনস্টিক পরীক্ষা নয়।"
    override val stsTitle: String = "বসা-থেকে-দাঁড়ানো (৫×)"
    override val tugTitle: String = "টাইমড আপ অ্যান্ড গো"
    override val gaitTitle: String = "হাঁটার গতি"
    override val stsDesc: String = "নিরাপদে যত দ্রুত সম্ভব পাঁচবার দাঁড়ান ও বসুন।"
    override val tugDesc: String = "দাঁড়ান, ৩ মিটার হাঁটুন, ঘুরে ফিরে এসে বসুন।"
    override val gaitDesc: String = "মাপা দূরত্ব নিজের স্বাভাবিক গতিতে হাঁটুন।"
    override val chooseMethod: String = "কীভাবে মাপতে চান?"
    override val methodCamera: String = "ক্যামেরা (শরীরের অবস্থান)"
    override val methodMotion: String = "ফোন বুকে ধরে (নড়াচড়া)"
    override val methodManual: String = "নিজে গুনে নিই"
    override val poseConsentTitle: String = "এর জন্য ক্যামেরা ব্যবহার করবেন?"
    override val poseConsentBody: String = "সামনের ক্যামেরা শুধু এই ফোনেই আপনার শরীরের অবস্থান শনাক্ত করে। আমরা কেবল নড়াচড়া গণনার জন্য প্রয়োজনীয় জয়েন্টের কোণ রাখি। কোনো ছবি বা ভিডিও নয়, এবং কিছুই ফোন থেকে বাইরে যায় না। এটি ঐচ্ছিক।"
    override val poseConsentPdpo: String = "আপনি যেকোনো সময় এটি পরিবর্তন করতে পারেন। (PDPO সম্মতি)"
    override val poseConsentAgree: String = "সম্মত, ক্যামেরা ব্যবহার করুন"
    override val poseConsentDecline: String = "এখন নয়"
    override val frameGuide: String = "ফোনটি ২-৩ মিটার দূরে খাড়াভাবে পাশ থেকে রাখুন যাতে আপনার কোমর, হাঁটু ও গোড়ালি সবই দেখা যায়।"
    override val inFrameLabel: String = "ফ্রেমে আছেন ✓"
    override val stepIntoView: String = "পুরোপুরি ফ্রেমে আসুন"
    override val kneeAngleLabel: String = "হাঁটুর কোণ"
    override val standsLabel: String = "দাঁড়ানো"
    override val holdChestGuide: String = "ফোনটি দুই হাতে বুকের সাথে সমতলভাবে ধরুন। সম্পূর্ণভাবে দাঁড়ান ও বসুন।"
    override val manualStsGuide: String = "শুরু চাপুন, নিরাপদ গতিতে পাঁচবার সম্পূর্ণ দাঁড়ান, তারপর থামুন চাপুন।"
    override val tugGuide: String = "শুরু করার সময় শুরু চাপুন, আবার বসলে থামুন চাপুন।"
    override val gaitGuide: String = "প্রথম দাগে শুরু চাপুন, মাপা দূরত্বের শেষে থামুন চাপুন।"
    override val distanceMeters: String = "দূরত্ব (মি)"
    override val timeLabel: String = "সময়"
    override val gaitSpeedLabel: String = "হাঁটার গতি"
    override val confirmAdjust: String = "মানটি নিশ্চিত করুন বা প্রয়োজনে সংশোধন করে সংরক্ষণ করুন।"
    override val again: String = "আবার"
    override val switchCamera: String = "ক্যামেরা পরিবর্তন করুন"
    override val cameraFrontLabel: String = "সামনের ক্যামেরা"
    override val cameraBackLabel: String = "পিছনের ক্যামেরা"
    override val studyMode: String = "স্টাডি মোড (ভ্যালিডেশন)"
    override val studyModeDesc: String = "প্রতিটি পরীক্ষার পরে রেফারেন্স মান লেখার ঘর ও ভ্যালিডেশন ফলাফলের স্ক্রিন দেখায়। শুধু ভ্যালিডেশন স্টাডির জন্য। দৈনন্দিন ব্যবহারের জন্য নয়।"
    override val openValidation: String = "ভ্যালিডেশন ফলাফল"
    override val validationTitle: String = "ভ্যালিডেশন"
    override val validationIntro: String = "প্রতিটি পরীক্ষা ও পদ্ধতিতে ফোন বনাম রেফারেন্সের মিল। ওয়েলনেস-মানের বেঞ্চমার্ক।"
    override val refPulseLabel: String = "রেফারেন্স পালস (bpm)। ৬০ সেকেন্ড হাতে গোনা"
    override val refDistanceLabel: String = "রেফারেন্স দূরত্ব (মি)। ফিতায় মাপা পথ"
    override val refSecondsLabel: String = "রেফারেন্স সময় (সে), সঙ্গীর স্টপওয়াচ"
    override val refOptionalHint: String = "ঐচ্ছিক। রেফারেন্স মাপা না হলে খালি রাখুন।"
    override val pairsLabel: String = "জোড়া"
    override val subjectsLabel: String = "অংশগ্রহণকারী"
    override val biasLabel: String = "বায়াস"
    override val loaLabel: String = "৯৫% LoA"
    override val iccLabel: String = "ICC(2,1)"
    override val maeLabel: String = "MAE"
    override val rmseLabel: String = "RMSE"
    override val mapeLabel: String = "MAPE"
    override val mcidLabel: String = "MCID"
    override val mcidPendingNote: String = "MCID ডিফল্টগুলো উদ্ধৃত প্রস্তাব। সম্পাদনাযোগ্য, চিকিৎসকের অনুমোদনের অপেক্ষায়।"
    override val verdictFit: String = "LoA MCID-এর মধ্যে। পরিবর্তন ট্র্যাক করার উপযুক্ত"
    override val verdictNotFit: String = "LoA MCID-এর চেয়ে বেশি। শুধু বড় পরিবর্তন ধরা পড়বে"
    override val verdictNoMcid: String = "MCID নির্ধারিত নেই। কোনো রায় নেই"
    override val notEnoughPairs: String = "কমপক্ষে ৩টি জোড়া দরকার"
    override val exportCsv: String = "CSV এক্সপোর্ট"
    override val noPairsYet: String = "এখনো কোনো ভ্যালিডেশন জোড়া নেই। স্টাডি মোড চালু করে একটি পরীক্ষা করুন এবং সংরক্ষণের আগে রেফারেন্স মান লিখুন।"
    override val resultsSavedLabel: String = "সংরক্ষিত ফলাফল"
    override val appearance: String = "রঙের থিম"
    override val vitalsCurrent: String = "বর্তমান"
    override val vitalsHistory: String = "ইতিহাস"
    override val speakResponses: String = "উত্তর শুনুন"
    override val voiceUnavailable: String = "এই ডিভাইসে ভয়েস ইনপুট সুবিধা নেই।"
    override val uploadDoc: String = "ডকুমেন্ট আপলোড করুন"
    override val uploadingLabel: String = "আপলোড হচ্ছে…"
    override val uploadFailed: String = "আপলোড ব্যর্থ হয়েছে।"
    override val joinVideoCall: String = "ভিডিও কলে যোগ দিন"
    override val videoConnecting: String = "সংযোগ হচ্ছে…"
    override val videoWaiting: String = "আপনার ডাক্তারের যোগ দেওয়ার অপেক্ষায়…"
    override val endCall: String = "কল শেষ করুন"
    override val videoPermNeeded: String = "ভিডিও কলের জন্য ক্যামেরা ও মাইক্রোফোনের অনুমতি প্রয়োজন।"
    override val authEnterCredentials: String = "আপনার ইমেইল ও পাসওয়ার্ড দিন।"
    override val authFillAll: String = "আপনার নাম, ইমেইল ও পাসওয়ার্ড পূরণ করুন।"
    override val authPasswordShort: String = "পাসওয়ার্ড কমপক্ষে ৬ অক্ষরের হতে হবে।"
    override val authAccountCreated: String = "অ্যাকাউন্ট তৈরি হয়েছে। ইমেইল নিশ্চিতকরণ প্রয়োজন হলে আপনার ইনবক্স দেখে সাইন ইন করুন।"
    override val unusualValueWarn: String = "এটি অস্বাভাবিক মনে হচ্ছে। যাচাই করে সংরক্ষণ করতে আবার চাপুন:"
    override val saveAnyway: String = "তবুও সংরক্ষণ করুন"
    override val deviceTitle: String = "হার্ট রেট স্ট্র্যাপ"
    override val deviceIntro: String = "বিশ্রাম ও ব্যায়ামের সময় ইসিজি-মানের হার্ট রেট পেতে একটি ব্লুটুথ চেস্ট স্ট্র্যাপ (যেমন Polar H10) সংযুক্ত করুন।"
    override val btPermNeeded: String = "স্ট্র্যাপ খুঁজে পেতে ও সংযোগ করতে ব্লুটুথ অনুমতি প্রয়োজন।"
    override val btGrant: String = "ব্লুটুথ অনুমতি দিন"
    override val btOff: String = "ব্লুটুথ বন্ধ আছে। ফোনের সেটিংস থেকে চালু করুন।"
    override val scan: String = "স্ট্র্যাপ খুঁজুন"
    override val scanningLabel: String = "খোঁজা হচ্ছে…"
    override val noStrapsFound: String = "এখনও কোনো স্ট্র্যাপ পাওয়া যায়নি। স্ট্র্যাপটি পরুন (ইলেকট্রোড ভিজিয়ে নিন) এবং ফোনের কাছে রাখুন।"
    override val connect: String = "সংযোগ করুন"
    override val disconnect: String = "সংযোগ বিচ্ছিন্ন করুন"
    override val forgetDevice: String = "এই স্ট্র্যাপটি মুছে ফেলুন"
    override val stateConnected: String = "সংযুক্ত"
    override val stateConnecting: String = "সংযোগ হচ্ছে…"
    override val stateReconnecting: String = "পুনরায় সংযোগ হচ্ছে…"
    override val stateDisconnected: String = "সংযুক্ত নয়"
    override val batteryLabel: String = "স্ট্র্যাপের ব্যাটারি"
    override val strapContactLost: String = "ত্বকের সংস্পর্শ নেই। স্ট্র্যাপটি ঠিক করুন।"
    override val strapWearHint: String = "ভালো সিগন্যালের জন্য স্ট্র্যাপটি বুকে আঁটসাঁট করে পরুন এবং ইলেকট্রোড প্যাড ভিজিয়ে নিন।"
    override val liveHr: String = "লাইভ হার্ট রেট"
    override val bpmUnit: String = "bpm"
    override val strapRestingTitle: String = "বিশ্রামকালীন হার্ট রেট (স্ট্র্যাপ)"
    override val strapRestingDesc: String = "চুপচাপ বসুন। স্ট্র্যাপ ৬০ সেকেন্ডের গড় নিয়ে রিডিংটি আপনার ভাইটালে সংরক্ষণ করবে।"
    override val strapRestingStart: String = "৬০ সেকেন্ডের বিশ্রাম হার্ট রেট রেকর্ড করুন"
    override val strapRestingRunning: String = "মাপা হচ্ছে, স্থির থাকুন…"
    override val strapRestingSaved: String = "বিশ্রামকালীন হার্ট রেট সংরক্ষিত হয়েছে।"
    override val strapNeeded: String = "আগে আপনার হার্ট রেট স্ট্র্যাপ সংযুক্ত করুন।"
    override val openDeviceManager: String = "স্ট্র্যাপ ম্যানেজার খুলুন"
    override val hrLiveTitle: String = "লাইভ সেশন (স্ট্র্যাপ)"
    override val hrLiveDesc: String = "চেস্ট স্ট্র্যাপের লাইভ হার্ট রেট দেখে ব্যায়াম করুন। ডাক্তার নির্ধারণ করে থাকলে আপনার টার্গেট জোন দেখা যাবে।"
    override val pickExercise: String = "নির্ধারিত ব্যায়াম"
    override val freeSession: String = "ফ্রি সেশন (প্রেসক্রিপশন ছাড়া)"
    override val targetZone: String = "টার্গেট জোন"
    override val noTargetZone: String = "কোনো টার্গেট জোন নির্ধারিত নেই"
    override val startSession: String = "সেশন শুরু করুন"
    override val stopSession: String = "থামুন"
    override val elapsed: String = "সময় গেছে"
    override val zoneBelow: String = "জোনের নিচে"
    override val zoneIn: String = "জোনের মধ্যে"
    override val zoneAbove: String = "জোনের উপরে"
    override val inZoneTime: String = "জোনে থাকা সময়"
    override val recoveryTitle: String = "রিকভারি পরীক্ষা"
    override val recoveryDesc: String = "বসে বিশ্রাম নিন। ৬০ সেকেন্ড পরে আপনার হার্ট রেট কতটা নেমেছে তা রেকর্ড করা হবে (এটি ওয়েলনেস সংখ্যা, রোগনির্ণয় নয়)।"
    override val recoverySkip: String = "রিকভারি এড়িয়ে যান"
    override val hrrLabel: String = "১ মিনিটের হার্ট রেট রিকভারি"
    override val logRehabSession: String = "রিহ্যাব সেশন লগ করুন"
    override val strapSessionSaved: String = "সেশন সংরক্ষিত হয়েছে।"
    override val studyCaptureTitle: String = "গবেষণা সেশন"
    override val studyCaptureIntro: String = "ফোনের সিগন্যাল (ক্যামেরা পালস, মোশন, স্টেপ) এবং চেস্ট স্ট্র্যাপ একই টাইমলাইনে রেকর্ড করে: বসে বিশ্রাম → ৬ মিনিট হাঁটা → বসে রিকভারি। গবেষণার জন্য পরিচয়বিহীন CSV ফাইল তৈরি হয়।"
    override val subjectCode: String = "সাবজেক্ট কোড"
    override val cohortLabel: String = "কোহর্ট"
    override val cohortHealthy: String = "সুস্থ"
    override val cohortCardiac: String = "কার্ডিয়াক"
    override val sexLabel: String = "লিঙ্গ"
    override val sexM: String = "পুরুষ"
    override val sexF: String = "নারী"
    override val fitzpatrickLabel: String = "ফিটজপ্যাট্রিক স্কিন টাইপ (I-VI)"
    override val betaBlockerLabel: String = "বিটা-ব্লকার / হার্ট রেট কমানোর ওষুধ খান"
    override val restingHrOptional: String = "বিশ্রাম হার্ট রেট (ঐচ্ছিক)"
    override val phaseDurations: String = "ধাপের সময়কাল (মিনিট)"
    override val restMinLabel: String = "বিশ্রাম"
    override val walkMinLabel: String = "হাঁটা"
    override val recoveryMinLabel: String = "রিকভারি"
    override val beginStudySession: String = "সেশন শুরু করুন"
    override val phaseRest: String = "বসে বিশ্রাম"
    override val phaseWalk: String = "৬ মিনিটের হাঁটা"
    override val phaseRecovery: String = "বসে রিকভারি"
    override val phaseDone: String = "সম্পন্ন"
    override val nextPhase: String = "পরের ধাপ"
    override val tapMarker: String = "মার্কার"
    override val fingerOnCamera: String = "আপনার আঙুল পুরোপুরি পেছনের ক্যামেরা ও ফ্ল্যাশের উপর রাখুন।"
    override val pocketPhone: String = "ফোনটি পকেটে রেখে হাঁটুন। রেকর্ডিং চলতে থাকবে।"
    override val studySaved: String = "সেশনের ফাইল সংরক্ষিত হয়েছে।"
    override val sessionFiles: String = "সেশনের ফাইল"
    override val shareFiles: String = "শেয়ার"
    override val deleteFile: String = "মুছুন"
    override val gridRowsLabel: String = "সারি"
    override val subjectCodeRequired: String = "আগে একটি সাবজেক্ট কোড লিখুন।"
    override val studyStrapFirst: String = "শুরুর আগে চেস্ট স্ট্র্যাপ সংযুক্ত করুন।"
    override val researchSessionEntry: String = "গবেষণা সেশন (স্ট্র্যাপ + ফোন)"
    override val batteryOptTitle: String = "ব্যাকগ্রাউন্ডে রেকর্ডিং চালু রাখুন"
    override val batteryOptBody: String = "কিছু ফোন স্ক্রিন বন্ধ হলে ব্লুটুথ রেকর্ডিং থামিয়ে দেয়। ফোন পকেটে থাকলেও লাইভ সেশন চালু রাখতে HridPindo-কে ব্যাটারি অপ্টিমাইজেশন উপেক্ষা করার অনুমতি দিন।"
    override val batteryOptBtn: String = "ব্যাকগ্রাউন্ড ব্যবহারের অনুমতি দিন"
    override val syncTitle: String = "ক্লাউড সিংক"
    override val syncWaiting: String = "আপলোডের অপেক্ষায়"
    override val syncAllDone: String = "স্ট্র্যাপের সব ডেটা সিংক হয়েছে।"
    override val syncNow: String = "এখনই সিংক করুন"
    override val syncSessionsWord: String = "সেশন"
    override val syncSamplesWord: String = "স্যাম্পল"
    override val getReady: String = "প্রস্তুত হোন, বসে পড়ুন…"
    override val assignedTestsTitle: String = "ডাক্তারের দেওয়া পরীক্ষা"
    override val assignedTestsHint: String = "নিচের হাঁটার পরীক্ষা / মুভমেন্ট পরীক্ষা দিয়ে এগুলো করুন, অথবা ক্লিনিক ভিজিটে করুন।"
    override val hcPrivacyTitle: String = "Health Connect ও আপনার গোপনীয়তা"
    override val hcPrivacyBody: String = "HridPindo এই ডিভাইসে Health Connect থেকে শুধু আপনার পদক্ষেপ (স্টেপ) সংখ্যার ইতিহাস পড়ে, যাতে দিনের সেরা ৬-মিনিট হাঁটা অনুমান করা যায়। পদক্ষেপের হিসাব আপনার ও আপনার কেয়ার টিমের জন্য HridPindo রেকর্ডে সংরক্ষিত থাকে। অন্য কোনো স্বাস্থ্য ডেটা আমরা পড়ি না, এবং Health Connect সেটিংসে গিয়ে যেকোনো সময় অনুমতি বাতিল করা যায়।"

    // email verification (2026-07-24) — ⚠️ Bangla needs review
    override val verifyEmailTitle: String = "আপনার ইমেইল যাচাই করুন"
    override val verifyEmailSubtitle: String = "আমরা ৬-সংখ্যার একটি কোড পাঠিয়েছি"
    override val verificationCode: String = "৬-সংখ্যার কোড"
    override val verifyAndContinue: String = "যাচাই করে এগিয়ে যান"
    override val verifying: String = "যাচাই করা হচ্ছে…"
    override val resendCode: String = "কোড পাননি? আবার পাঠান"
    override val codeResent: String = "কোড আবার পাঠানো হয়েছে। ইনবক্স দেখুন।"
    override val codeHint: String = "কোড আসতে এক মিনিট লাগতে পারে। স্প্যাম ফোল্ডারও দেখুন।"
    override val authCodeInvalid: String = "ইমেইলে পাঠানো ৬-সংখ্যার কোডটি লিখুন।"
    override val authEmailNotConfirmed: String = "আপনার ইমেইল এখনও যাচাই হয়নি। নতুন একটি কোড পাঠানো হয়েছে।"
    override val authBack: String = "← ফিরে যান"
    override val authEmailRateLimited: String = "অনেকবার যাচাই-ইমেইল চাওয়া হয়েছে। কয়েক মিনিট পরে আবার পাঠান চাপুন।"
    override val syncFailed: String = "শেষ আপলোড ব্যর্থ হয়েছে"
    override val syncRetryHint: String = "আপনার তথ্য এই ফোনেই নিরাপদে আছে এবং সংযোগ ঠিক হলে নিজে থেকেই আপলোড হবে।"

    override val wellbeingTitle: String = "সুস্থতা"
    override val wellbeingCheckTitle: String = "আপনি কেমন বোধ করছেন"
    override val wellbeingCheckHint: String = "কয়েকটি ছোট প্রশ্ন। আপনার উত্তর শুধু আপনার ডাক্তারের কাছে যাবে, অন্য কারও কাছে নয়।"
    override val wellbeingMood: String = "মন"
    override val wellbeingWorry: String = "দুশ্চিন্তা"
    override val wellbeingRecall: String = "গত ২ সপ্তাহে, নিচের কোনটিতে আপনি কতবার কষ্ট পেয়েছেন?"
    override val wellbeingSubmit: String = "ডাক্তারের কাছে পাঠান"
    override val wellbeingCancel: String = "এখন নয়"
    override val wellbeingAnswerAll: String = "অনুগ্রহ করে সব প্রশ্নের উত্তর দিন।"
    override val wellbeingThanks: String = "ধন্যবাদ, আপনার ডাক্তার এটি দেখবেন।"
    override val tobaccoTitle: String = "তামাক"
    override val tobaccoHint: String = "তামাক ছাড়াই আপনার হৃদয়ের জন্য সবচেয়ে উপকারী কাজ। এখানে কোনো বিচার নেই। সত্যি উত্তর দিলে ডাক্তার আপনাকে ভালোভাবে সাহায্য করতে পারবেন।"
    override val tobaccoNever: String = "আমি কখনো তামাক ব্যবহার করিনি"
    override val tobaccoFormer: String = "আগে করতাম, এখন ছেড়ে দিয়েছি"
    override val tobaccoCurrent: String = "আমি এখন তামাক ব্যবহার করি"
    override val tobaccoSmokeless: String = "আমি জর্দা, গুল বা সাদাপাতাও ব্যবহার করি"
    override val eduTitle: String = "আপনার হৃদয় সম্পর্কে জানুন"
    override val eduHint: String = "আপনার চিকিৎসা দলের পাঠানো ছোট লেখা।"
    override val eduEmpty: String = "এখনো পড়ার কিছু নেই।"
    override val eduUnavailable: String = "এই মুহূর্তে লেখাগুলো আনা যায়নি। ইন্টারনেট সংযোগ দেখে আবার চেষ্টা করুন।"
    override val eduCached: String = "সংরক্ষিত কপি দেখানো হচ্ছে। নতুন লেখা থাকতে পারে।"
    override val eduRead: String = "পড়ুন"
    override val eduDone: String = "আমি এটি পড়েছি"

    override val detectedTitle: String = "আমরা যে কার্যকলাপ দেখেছি"
    override val detectedHint: String = "আপনি চলাফেরা করার সময় স্ট্র্যাপ এগুলো রেকর্ড করেছে। এটি কি আপনার পুনর্বাসন ব্যায়াম ছিল?"
    override val detectedConfirm: String = "হ্যাঁ, এটি আমার ব্যায়াম ছিল"
    override val detectedReject: String = "না, এটি অন্য কিছু ছিল"
    override val recentTitle: String = "আপনার সাম্প্রতিক ব্যায়াম"
    override val recentEmpty: String = "আপনি যে সেশন লিখে রাখবেন বা নিশ্চিত করবেন সেগুলো এখানে দেখা যাবে।"
    override val srcStrap: String = "চেস্ট স্ট্র্যাপ"
    override val srcManual: String = "আপনি লিখেছেন"
    override val srcAuto: String = "স্বয়ংক্রিয়ভাবে শনাক্ত"
    override val testStrapOn: String = "চেস্ট স্ট্র্যাপ সংযুক্ত। এই পরীক্ষার সাথে আপনার হার্ট রেট রেকর্ড হবে।"
    override val testStrapWaiting: String = "চেস্ট স্ট্র্যাপ সংযুক্ত হচ্ছে।"
    override val testStrapOff: String = "চেস্ট স্ট্র্যাপ নেই। হার্ট রেটও রেকর্ড করতে চাইলে আগে একটি সংযুক্ত করুন।"
    override val dueTestsTitle: String = "আপনার ডাক্তার যে পরীক্ষাগুলো দিয়েছেন"
    override val dueTestsHint: String = "এখনই করতে একটিতে চাপ দিন।"
    override val minutesShort: String = "মিনিট"
    override val avgLabel: String = "গড়"
    override val peakLabel: String = "সর্বোচ্চ"
    override val recoveryLabel: String = "রিকভারি"

    override val ppgWeakHint: String = "কোনো স্পন্দন পাওয়া যাচ্ছে না। ক্যামেরার লেন্স ও ফ্ল্যাশ আঙুল দিয়ে পুরোপুরি ঢেকে স্থির রাখুন।"
    override val rhythmPatientTitle: String = "অনুগ্রহ করে আপনার ডাক্তারের সাথে কথা বলুন"
    override val rhythmPatientBody: String = "আপনার সাম্প্রতিক রেকর্ডিংয়ের একটিতে এমন কিছু আছে যা আপনার ডাক্তারের দেখা উচিত। এটি জরুরি অবস্থা নয় এবং এর মানে এই নয় যে কিছু ভুল হয়েছে। তবে সুবিধামতো তাঁর সাথে যোগাযোগ করুন। অসুস্থ বোধ করলে বিপদের-লক্ষণ পাতার নির্দেশ মেনে চলুন।"
    override val everythingTitle: String = "সবকিছু রেকর্ড করুন"
    override val everythingHint: String = "ছোট নমুনার বদলে পুরো ইসিজি রেকর্ড করে। ডাক্তারের জন্য বেশি তথ্য, তবে ব্যাটারি ও জায়গা অনেক বেশি লাগে।"
    override val autoTitle: String = "নিজে থেকেই শুরু হবে"
    override val autoPairHint: String = "আপনার ফোন নিজেই স্ট্র্যাপটি খুঁজে নেবে, আপনাকে শুধু এটি পরতে হবে।"
    override val autoOnHint: String = "আপনার ফোন এই স্ট্র্যাপের জন্য অপেক্ষা করছে।"
    override val autoPairCta: String = "ফোনের সাথে যুক্ত করুন"
    override val autoPairFailed: String = "যুক্ত করা যায়নি। স্ট্র্যাপটি পরা আছে ও কাছে আছে কিনা দেখুন।"
    override val autoExplain: String = "স্ট্র্যাপ পরলেই রেকর্ডিং নিজে থেকে শুরু হবে। খুলে ফেললে বন্ধ হয়ে সেভ হয়ে যাবে। অ্যাপ খোলার দরকার নেই।"
    override val autoForget: String = "স্বয়ংক্রিয়ভাবে করা বন্ধ করুন"

    override val capTitle: String = "একটানা রেকর্ডিং"
    override val capBody: String = "পুরো সময় জুড়ে হৃদস্পন্দন, বিট-টু-বিট ব্যবধান ও নড়াচড়া রেকর্ড করে, সেই সঙ্গে দিনভর অল্প সময়ের ইসিজি নমুনা নেয়। সিংক না করা পর্যন্ত সব তথ্য এই ফোনেই থাকে।"
    override val capStart: String = "রেকর্ডিং শুরু করুন"
    override val capStop: String = "রেকর্ডিং বন্ধ করুন"
    override val capRecording: String = "রেকর্ড হচ্ছে"
    override val capEcgOn: String = "ইসিজি নমুনা নেওয়া হচ্ছে"
    override val capEcgWaiting: String = "পরবর্তী ইসিজি নমুনার সময় নির্ধারিত"
    override val capWritten: String = "সংরক্ষিত"
    override val capDropped: String = "স্যাম্পল বাদ পড়েছে (ফোন ব্যস্ত ছিল)"
    override val capStorageLow: String = "ফোনের জায়গা কমে আসছে। রেকর্ডিং চালু রাখতে শীঘ্রই কিছু জায়গা খালি করুন।"
    override val capStorageStop: String = "রেকর্ড করার মতো যথেষ্ট জায়গা নেই। কিছু জায়গা খালি করে আবার চেষ্টা করুন।"
    override val capNoPmd: String = "এই স্ট্র্যাপ থেকে কাঁচা ইসিজি পাওয়া যায় না। হৃদস্পন্দন রেকর্ডিং তবুও চলবে।"
    override val capRecovered: String = "গতবারের অসম্পূর্ণ রেকর্ডিং উদ্ধার করা হয়েছে।"

    override val recTitle: String = "আমার রেকর্ডিং"
    override val recIntro: String = "আপনার হৃদস্পন্দনের রেকর্ডিং এই ফোনেই এনক্রিপ্ট করা অবস্থায় ছয় মাস রাখা হয়। আপনি চাইলে যেকোনো সময় মুছে ফেলতে পারেন।"
    override val recEmpty: String = "এই ফোনে এখনো কোনো রেকর্ডিং নেই।"
    override val recWears: String = "রেকর্ডিং"
    override val recBeats: String = "হৃদস্পন্দন"
    override val recEvents: String = "ডাক্তারের দেখার জন্য চিহ্নিত মুহূর্ত"
    override val recStored: String = "এই ফোনে সংরক্ষিত"
    override val recUnreadable: String = "এই রেকর্ডিংটি আর এই ফোনে খোলা যাচ্ছে না (সাধারণত স্ক্রিন-লক পরিবর্তনের পর নিরাপত্তা কী বদলে যায়)। আপনি এটি মুছে ফেলতে পারেন।"
    override val recDelete: String = "আমার সব রেকর্ডিং মুছে ফেলুন"
    override val recDeleteConfirm: String = "সব মুছে ফেলবেন?"
    override val recDeleteBody: String = "এতে এই ফোনে থাকা সব রেকর্ডিং মুছে যাবে। আপনার ডাক্তার ইতিমধ্যে যে সারসংক্ষেপ পেয়েছেন তা অপরিবর্তিত থাকবে। এটি আর ফেরানো যাবে না।"
    override val recDeleted: String = "এই ফোন থেকে আপনার রেকর্ডিংগুলো মুছে ফেলা হয়েছে।"
    override val recCancel: String = "বাতিল"
    override val recWhere: String = "কোথায় কী থাকে: আপনার পূর্ণ বিট-টু-বিট রেকর্ড ছয় মাস এই ফোনেই থাকে। আপনার কেয়ার টিম সারসংক্ষেপ পায়। ডাক্তার নির্দিষ্ট কোনো মুহূর্ত না চাইলে পুরো কাঁচা সিগন্যাল ফোনেই থেকে যায়।"

    override val consentTitle: String = "রেকর্ডিং শুরু করার আগে"
    override val consentWhat: String = "কী রেকর্ড হয়: স্ট্র্যাপ পরা অবস্থায় একটানা আপনার হৃদস্পন্দন ও দুই স্পন্দনের মধ্যে সঠিক সময়; আপনার নড়াচড়া; এবং দিনভর হৃদযন্ত্রের বৈদ্যুতিক সংকেতের (ইসিজি) স্বল্পস্থায়ী নমুনা।"
    override val consentWhere: String = "কোথায় থাকে: পূর্ণ রেকর্ড এনক্রিপ্ট করা অবস্থায় ছয় মাস এই ফোনেই থাকে। আপনার কেয়ার টিম সারসংক্ষেপ ও পর্যালোচনার জন্য চিহ্নিত মুহূর্তগুলো পান। ডাক্তার নির্দিষ্ট কোনো মুহূর্ত চাইলে তবেই সম্পূর্ণ কাঁচা সিগন্যাল পাঠানো হয় (এতে আপনার মোবাইল ডেটা ব্যবহৃত হতে পারে) এবং ক্লিনিক সাত দিন পর কাঁচা সিগন্যাল মুছে ফেলে।"
    override val consentHow: String = "কত দিন: সারসংক্ষেপ আপনার মেডিকেল রেকর্ডে থাকে। এই ফোনের বিস্তারিত রেকর্ড ছয় মাস পর নিজে থেকেই মুছে যায়।"
    override val consentRights: String = "আপনার অধিকার: আপনি যেকোনো সময় রেকর্ডিং বন্ধ করতে পারেন, এক ট্যাপে এই ফোনের সব তথ্য মুছে ফেলতে পারেন, এবং যেকোনো সময় এই অনুমতি প্রত্যাহার করতে পারেন। প্রত্যাহার করলে আগে পাওয়া চিকিৎসায় কোনো প্রভাব পড়বে না।"
    override val consentNotDiagnostic: String = "এটি আপনার পুনর্বাসনের জন্য পর্যবেক্ষণ, কোনো ডায়াগনস্টিক পরীক্ষা নয়। অ্যাপ পরিমাপ ও বর্ণনা করে; আপনার হৃদস্পন্দনের ছন্দের অর্থ কী তা বলে না। সেটি কেবল আপনার ডাক্তারই বলতে পারেন।"
    override val consentAgree: String = "আমি বুঝেছি, রেকর্ডিং শুরু করুন"
    override val consentDecline: String = "এখন নয়"
    override val consentNeeded: String = "রেকর্ডিংয়ের জন্য আগে আপনার অনুমতি প্রয়োজন।"

    override val phTitle: String = "ফোন ছাড়াই রেকর্ড করুন"
    override val phBody: String = "স্ট্র্যাপ নিজে নিজেই আপনার হৃদস্পন্দন রেকর্ড করতে পারে, তাই ফোন সঙ্গে না রাখলেও চলবে। এটি দুই স্পন্দনের মধ্যবর্তী সময় সংরক্ষণ করে। হৃদস্পন্দনের ধারা ও তারতম্যের জন্য যা যথেষ্ট, তবে ইসিজি বা নড়াচড়ার তথ্য থাকবে না। পরে স্ট্র্যাপটি ফোনের কাছে আনলে রেকর্ডিং নিয়ে আসা যাবে।"
    override val phStart: String = "স্ট্র্যাপে রেকর্ডিং শুরু করুন"
    override val phStop: String = "স্ট্র্যাপের রেকর্ডিং বন্ধ করুন"
    override val phRecording: String = "স্ট্র্যাপ নিজে থেকেই রেকর্ড করছে"
    override val phIdle: String = "স্ট্র্যাপ এখন রেকর্ড করছে না"
    override val phStored: String = "স্ট্র্যাপে অপেক্ষমাণ"
    override val phImport: String = "নিয়ে আসুন"
    override val phImporting: String = "রেকর্ডিং নিয়ে আসা হচ্ছে…"
    override val phImported: String = "রেকর্ডিং নিয়ে এসে আপনার রেকর্ডে যুক্ত করা হয়েছে।"
    override val phNone: String = "স্ট্র্যাপে কিছু সংরক্ষিত নেই।"
    override val phNotReady: String = "আগে স্ট্র্যাপ সংযুক্ত করুন। এটি চালু করতে সরাসরি সংযোগ প্রয়োজন।"
    override val phSyncClock: String = "স্ট্র্যাপের ঘড়ি ঠিক করুন"
    override val phFirmware: String = "স্ট্র্যাপ ফার্মওয়্যার"

    override val syncSummariesDone: String = "সারসংক্ষেপ আপনার কেয়ার টিমের সঙ্গে সিংক হয়েছে।"
    override val syncRawNote: String = "পূর্ণ রেকর্ডিং এই ফোনেই থাকে। ডাক্তার নির্দিষ্ট কোনো মুহূর্ত চাইলে তবেই সেটি পাঠানো হয়। এটি নিজে থেকেই হয়, আপনাকে কিছু করতে হবে না।"
    override val syncCheckRequests: String = "এখনই সিংক করুন"
    override val strideNotCalibrated: String = "আগে স্ট্রাইড-ক্যালিব্রেশন হাঁটা করুন। সেটা ছাড়া এই পরীক্ষা কেবল পদক্ষেপ গোনে, যা মিটারে মাপা দূরত্বের সঙ্গে তুলনা করা যায় না।"
}

/** Kept as top-level vals so Swift still sees `StringsKt.EnStrings`. */
val EnStrings: Strings = EnStringsImpl
val BnStrings: Strings = BnStringsImpl


fun stringsFor(lang: Lang): Strings = if (lang == Lang.BN) BnStrings else EnStrings
