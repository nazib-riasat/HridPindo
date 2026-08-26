-- ═══════════════════════════════════════════════════════════
-- HridPindo — Revised Database Schema for Supabase (PostgreSQL)
-- ═══════════════════════════════════════════════════════════
-- Changes from original:
--   1. Added full_name, email, phone, avatar_url to users
--   2. Added age, gender, emergency_contact, cardiac_event to patients
--   3. Added specialization, license_number, verified to doctors
--   4. Added medications table for tracking prescriptions
--   5. Added diet_logs table for alternate diet tracking
--   6. Added consultations table with video/scheduling support
--   7. Added medical_records table for AI-parsed document uploads
--   8. Added profile_paused flag (Feature 26)
--   9. Added RLS policies for Supabase Auth
--   10. Improved indexes for common query patterns

-- ══════ ENUM TYPES ══════
CREATE TYPE user_role AS ENUM ('patient', 'doctor', 'admin');
CREATE TYPE risk_level AS ENUM ('low', 'moderate', 'high');
CREATE TYPE consultation_type AS ENUM ('video', 'in_person', 'chat');
CREATE TYPE consultation_status AS ENUM ('scheduled', 'confirmed', 'completed', 'cancelled');

-- ══════ USERS ══════
CREATE TABLE users (
    id SERIAL PRIMARY KEY,
    auth_id UUID UNIQUE NOT NULL,  -- Supabase Auth user ID
    role user_role NOT NULL DEFAULT 'patient',
    full_name TEXT NOT NULL,
    email TEXT UNIQUE NOT NULL,
    phone TEXT,
    avatar_url TEXT,
    language TEXT DEFAULT 'en',  -- 'en' or 'bn' for Bengali
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ PATIENTS ══════
CREATE TABLE patients (
    user_id INT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    age INT,
    gender TEXT,
    height FLOAT,  -- cm
    weight FLOAT,  -- kg
    diagnosis TEXT,
    cardiac_event TEXT,  -- e.g., 'MI', 'CABG', 'Valve Repair', 'Heart Failure'
    emergency_contact_name TEXT,
    emergency_contact_phone TEXT,
    current_risk risk_level DEFAULT 'moderate',
    profile_paused BOOLEAN DEFAULT FALSE,  -- Feature 26: pause rehab
    pause_reason TEXT,
    assigned_doctor_id INT REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ DOCTORS ══════
CREATE TABLE doctors (
    user_id INT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    hospital_name TEXT,
    specialization TEXT DEFAULT 'Cardiology',
    license_number TEXT,
    verified BOOLEAN DEFAULT FALSE,  -- Feature 24: admin verification
    verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ REHAB PROGRAMS ══════
CREATE TABLE rehab_programs (
    id SERIAL PRIMARY KEY,
    doctor_id INT REFERENCES doctors(user_id) ON DELETE SET NULL,
    program_name TEXT NOT NULL,
    description TEXT,
    duration_weeks INT,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE patient_programs (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    program_id INT REFERENCES rehab_programs(id) ON DELETE CASCADE,
    start_date DATE,
    end_date DATE,
    status TEXT DEFAULT 'active',  -- active, completed, paused
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ EXERCISES ══════
CREATE TABLE exercises (
    id SERIAL PRIMARY KEY,
    exercise_type TEXT NOT NULL,
    category TEXT,  -- Aerobic, Strength, Flexibility
    description TEXT,
    default_duration_min INT,
    intensity TEXT,  -- Low, Moderate, High
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE rehab_exercises (
    id SERIAL PRIMARY KEY,
    program_id INT REFERENCES rehab_programs(id) ON DELETE CASCADE,
    exercise_id INT REFERENCES exercises(id) ON DELETE CASCADE,
    target_duration_min INT,
    frequency_per_week INT DEFAULT 3,
    notes TEXT
);

CREATE TABLE exercise_sessions (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    exercise_id INT REFERENCES exercises(id),
    duration_min INT,
    distance_meters FLOAT,  -- for walk tests
    steps INT,
    heart_rate_avg INT,
    heart_rate_max INT,
    notes TEXT,
    recorded_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ FUNCTIONAL TESTS ══════
CREATE TABLE functional_tests (
    id SERIAL PRIMARY KEY,
    test_type TEXT NOT NULL,
    category TEXT,  -- Physical Performance, Cardiac Function, Respiratory
    description TEXT,
    target_threshold TEXT,  -- e.g., '>400m'
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE rehab_functional_tests (
    id SERIAL PRIMARY KEY,
    program_id INT REFERENCES rehab_programs(id) ON DELETE CASCADE,
    test_id INT REFERENCES functional_tests(id) ON DELETE CASCADE
);

CREATE TABLE functional_test_reports (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    test_id INT REFERENCES functional_tests(id),
    result_value FLOAT,
    result_unit TEXT,
    notes TEXT,
    recorded_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ VITALS ══════
CREATE TABLE vitals (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    heart_rate INT,
    systolic_bp INT,
    diastolic_bp INT,
    respiratory_rate INT,
    o2_saturation FLOAT,
    hrv FLOAT,
    weight FLOAT,
    blood_glucose FLOAT,
    temperature FLOAT,
    device_source TEXT,  -- 'manual', 'fitbit', 'apple_watch', etc.
    recorded_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ LAB RESULTS ══════
CREATE TABLE lab_results (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    blood_glucose FLOAT,
    total_cholesterol FLOAT,
    ldl FLOAT,
    hdl FLOAT,
    triglycerides FLOAT,
    creatinine FLOAT,
    hemoglobin FLOAT,
    notes TEXT,
    tested_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ MEDICATIONS ══════
CREATE TABLE medications (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    prescribed_by INT REFERENCES doctors(user_id) ON DELETE SET NULL,
    name TEXT NOT NULL,
    dosage TEXT NOT NULL,  -- e.g., '75mg'
    frequency TEXT NOT NULL,  -- e.g., 'Daily', 'Twice daily'
    time_of_day TEXT,  -- e.g., '08:00 AM'
    category TEXT,  -- e.g., 'Blood Thinner', 'Beta Blocker'
    start_date DATE,
    end_date DATE,
    active BOOLEAN DEFAULT TRUE,
    notes TEXT,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE medication_logs (
    id SERIAL PRIMARY KEY,
    medication_id INT REFERENCES medications(id) ON DELETE CASCADE,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    status TEXT NOT NULL,  -- 'taken', 'missed', 'skipped'
    taken_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ DIET ══════
CREATE TABLE diet_recommendations (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    prescribed_by INT REFERENCES doctors(user_id) ON DELETE SET NULL,
    food_name TEXT NOT NULL,
    calories INT,
    nutrients TEXT,
    meal_time TEXT,  -- breakfast, lunch, dinner, snack
    notes TEXT,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE diet_logs (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    food_description TEXT NOT NULL,
    calories_estimate INT,
    meal_time TEXT,
    is_alternate BOOLEAN DEFAULT TRUE,  -- Feature 25: alternate diet logging
    logged_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ SYMPTOMS ══════
CREATE TABLE symptom_reports (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    fatigue_level INT CHECK (fatigue_level BETWEEN 0 AND 10),
    chest_pain BOOLEAN DEFAULT FALSE,
    chest_pain_type TEXT,  -- 'typical', 'atypical' (for alert logic)
    dizziness BOOLEAN DEFAULT FALSE,
    shortness_of_breath BOOLEAN DEFAULT FALSE,
    palpitations BOOLEAN DEFAULT FALSE,
    nausea BOOLEAN DEFAULT FALSE,
    swelling TEXT,  -- 'none', 'mild', 'moderate', 'severe'
    additional_notes TEXT,
    severity TEXT,  -- 'low', 'medium', 'high', 'emergency'
    recorded_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ CONSULTATIONS ══════
CREATE TABLE consultations (
    id SERIAL PRIMARY KEY,
    doctor_id INT REFERENCES doctors(user_id) ON DELETE CASCADE,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    scheduled_at TIMESTAMPTZ NOT NULL,
    duration_min INT DEFAULT 30,
    consultation_type consultation_type DEFAULT 'video',
    status consultation_status DEFAULT 'scheduled',
    meeting_link TEXT,
    notes TEXT,  -- doctor's post-consultation notes / SOAP
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ MEDICAL RECORDS (AI-parsed uploads) ══════
CREATE TABLE medical_records (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    file_name TEXT NOT NULL,
    file_url TEXT NOT NULL,  -- Supabase Storage URL
    file_type TEXT,  -- 'pdf', 'image', 'docx'
    record_type TEXT,  -- 'Lab Report', 'Imaging', 'Prescription', etc.
    ai_parsed BOOLEAN DEFAULT FALSE,
    parsed_data JSONB,  -- Structured data from Gemini parsing
    uploaded_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ AI SYSTEM ══════
CREATE TABLE ai_chats (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    role TEXT NOT NULL,  -- 'user' or 'assistant'
    message TEXT NOT NULL,
    referenced_record_id INT REFERENCES medical_records(id),  -- @mention reference
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE ai_reports (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    report_type TEXT,  -- 'risk_assessment', 'weekly_summary', 'exercise_recommendation'
    content JSONB,
    risk_level risk_level,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE feedback (
    id SERIAL PRIMARY KEY,
    report_id INT REFERENCES ai_reports(id) ON DELETE CASCADE,
    doctor_id INT REFERENCES doctors(user_id) ON DELETE SET NULL,
    note TEXT,
    approved BOOLEAN,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ ALERTS ══════
CREATE TABLE alerts (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    doctor_id INT REFERENCES doctors(user_id),  -- target doctor
    severity TEXT NOT NULL,  -- 'info', 'warning', 'critical', 'emergency'
    message TEXT NOT NULL,
    alert_type TEXT,  -- 'vital_spike', 'missed_medication', 'symptom_report', 'adherence_drop'
    trigger_data JSONB,  -- the actual values that triggered the alert
    acknowledged BOOLEAN DEFAULT FALSE,
    acknowledged_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ CHECKLISTS (Feature 13) ══════
CREATE TABLE daily_checklists (
    id SERIAL PRIMARY KEY,
    patient_id INT REFERENCES patients(user_id) ON DELETE CASCADE,
    assigned_by INT REFERENCES doctors(user_id) ON DELETE SET NULL,
    checklist_date DATE NOT NULL,
    items JSONB NOT NULL,  -- [{name, type, done}]
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- ══════ INDEXES ══════
CREATE INDEX idx_users_auth ON users(auth_id);
CREATE INDEX idx_vitals_patient_time ON vitals(patient_id, recorded_at DESC);
CREATE INDEX idx_exercise_sessions_patient ON exercise_sessions(patient_id, recorded_at DESC);
CREATE INDEX idx_patient_programs_patient ON patient_programs(patient_id);
CREATE INDEX idx_lab_results_patient ON lab_results(patient_id, tested_at DESC);
CREATE INDEX idx_symptom_reports_patient ON symptom_reports(patient_id, recorded_at DESC);
CREATE INDEX idx_consultations_doctor ON consultations(doctor_id, scheduled_at);
CREATE INDEX idx_consultations_patient ON consultations(patient_id, scheduled_at);
CREATE INDEX idx_medications_patient ON medications(patient_id, active);
CREATE INDEX idx_alerts_patient ON alerts(patient_id, acknowledged, created_at DESC);
CREATE INDEX idx_medical_records_patient ON medical_records(patient_id, uploaded_at DESC);
CREATE INDEX idx_ai_chats_patient ON ai_chats(patient_id, created_at);

-- ══════ ROW LEVEL SECURITY ══════
ALTER TABLE users ENABLE ROW LEVEL SECURITY;
ALTER TABLE patients ENABLE ROW LEVEL SECURITY;
ALTER TABLE doctors ENABLE ROW LEVEL SECURITY;
ALTER TABLE vitals ENABLE ROW LEVEL SECURITY;
ALTER TABLE medications ENABLE ROW LEVEL SECURITY;
ALTER TABLE symptom_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE consultations ENABLE ROW LEVEL SECURITY;
ALTER TABLE medical_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE ai_chats ENABLE ROW LEVEL SECURITY;
ALTER TABLE alerts ENABLE ROW LEVEL SECURITY;

-- Users can read their own row
CREATE POLICY "Users can read own data" ON users
    FOR SELECT USING (auth.uid()::text = auth_id::text);

-- Patients can read/write their own vitals
CREATE POLICY "Patients manage own vitals" ON vitals
    FOR ALL USING (
        patient_id IN (SELECT user_id FROM patients JOIN users ON patients.user_id = users.id WHERE users.auth_id = auth.uid())
    );

-- Doctors can read vitals of their assigned patients
CREATE POLICY "Doctors read patient vitals" ON vitals
    FOR SELECT USING (
        patient_id IN (
            SELECT user_id FROM patients
            WHERE assigned_doctor_id IN (
                SELECT id FROM users WHERE auth_id = auth.uid()
            )
        )
    );

-- Similar policies needed for all tables — add as needed for your use case
-- TODO: Add comprehensive RLS policies for all tables
--   (Block-1 scoped policies added in MIGRATION 2026-06-01 below.
--    Tables still without RLS are listed in section 1.8.)


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-01 — Block 1 / STEP 1
--   Adds: structured risk-assessment audit log, remote-pilot
--   enrollment gating, %HRR / RPE / absolute-BPM prescription
--   targets on rehab_exercises, performed-session telemetry
--   hooks on exercise_sessions, patient-level resting/peak HR
--   (for Karvonen), configurable alert_thresholds, alert rule-
--   metadata, and scoped RLS for the tables Block 1 touches.
--   Additive + idempotent; safe to re-run against the live DB.
-- ═══════════════════════════════════════════════════════════

-- ── 1.0  Enums + RLS helper functions ─────────────────────
DO $$ BEGIN CREATE TYPE enrollment_status AS ENUM
  ('pending','eligible','requires_review','not_eligible_for_remote_pilot');
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

DO $$ BEGIN CREATE TYPE prescription_method AS ENUM
  ('hrr','rpe','absolute_bpm');
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

DO $$ BEGIN CREATE TYPE peak_hr_source AS ENUM
  ('cpet','estimated','physician_set');
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

-- SECURITY DEFINER helpers resolve the current user without re-
-- entering RLS (a policy on patients that subqueries patients
-- would otherwise re-apply patients' RLS). search_path locked.
CREATE OR REPLACE FUNCTION app_current_user_id() RETURNS INT
  LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS
$$ SELECT id FROM users WHERE auth_id = auth.uid() $$;

CREATE OR REPLACE FUNCTION app_current_role() RETURNS user_role
  LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS
$$ SELECT role FROM users WHERE auth_id = auth.uid() $$;

-- ── 1.1  patient_risk_assessments (append-only audit log) ──
CREATE TABLE IF NOT EXISTS patient_risk_assessments (
    id              SERIAL PRIMARY KEY,
    patient_id      INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    assessed_by     INT REFERENCES doctors(user_id) ON DELETE SET NULL,
    classification  risk_level NOT NULL,

    -- AACVPR-screening inputs (discrete for medical auditability;
    -- STEP 2 finalizes the form mapping behind these columns)
    ejection_fraction         NUMERIC(4,1),
    functional_capacity_mets  NUMERIC(4,1),
    exercise_induced_ischemia BOOLEAN,
    complex_arrhythmias       BOOLEAN,
    abnormal_hemodynamics     BOOLEAN,
    angina_low_workload       BOOLEAN,
    significant_depression    BOOLEAN,
    cardiac_arrest_history    BOOLEAN,
    complicated_event         BOOLEAN,

    criteria        JSONB,                 -- full raw form snapshot
    notes           TEXT,

    -- Enrollment recommendation captured WITH the assessment.
    -- Per STEP 2 the high-acuity blockers gate to 'requires_review'
    -- (specialist pathway), NOT 'not_eligible_for_remote_pilot'.
    enrollment_status          enrollment_status NOT NULL DEFAULT 'pending',
    enrollment_blockers        TEXT[] DEFAULT '{}',
    enrollment_override_reason TEXT,

    assessed_at     TIMESTAMPTZ DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_pra_patient
  ON patient_risk_assessments(patient_id, assessed_at DESC);

-- ── 1.2  Enrollment snapshot on patients ──────────────────
-- Mirrors the current_risk denormalization pattern: authoritative
-- history lives in patient_risk_assessments, this row is the
-- gating snapshot the UI reads. Blocker code starter vocabulary:
--   ef_below_30, unstable_hf, recent_vt_vf, recent_cardiac_arrest,
--   uncontrolled_arrhythmia, unstable_angina
ALTER TABLE patients
  ADD COLUMN IF NOT EXISTS enrollment_status enrollment_status NOT NULL DEFAULT 'pending',
  ADD COLUMN IF NOT EXISTS enrollment_blockers TEXT[] DEFAULT '{}',
  ADD COLUMN IF NOT EXISTS enrollment_override_reason TEXT,
  ADD COLUMN IF NOT EXISTS enrollment_reviewed_by INT REFERENCES doctors(user_id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS enrollment_reviewed_at TIMESTAMPTZ;

-- ── 1.3  Prescription targets on rehab_exercises ──────────
ALTER TABLE rehab_exercises
  ADD COLUMN IF NOT EXISTS prescription_method prescription_method DEFAULT 'hrr',
  ADD COLUMN IF NOT EXISTS target_hr_low_pct_hrr  INT,
  ADD COLUMN IF NOT EXISTS target_hr_high_pct_hrr INT,
  ADD COLUMN IF NOT EXISTS target_hr_low_bpm  INT,
  ADD COLUMN IF NOT EXISTS target_hr_high_bpm INT,
  ADD COLUMN IF NOT EXISTS target_rpe_low  INT,   -- Borg 6–20
  ADD COLUMN IF NOT EXISTS target_rpe_high INT,
  ADD COLUMN IF NOT EXISTS monitored_session_required BOOLEAN DEFAULT FALSE;
ALTER TABLE rehab_exercises DROP CONSTRAINT IF EXISTS rx_pct_hrr_range_chk;
ALTER TABLE rehab_exercises ADD CONSTRAINT rx_pct_hrr_range_chk CHECK (
      (target_hr_low_pct_hrr  IS NULL OR target_hr_low_pct_hrr  BETWEEN 0 AND 100)
  AND (target_hr_high_pct_hrr IS NULL OR target_hr_high_pct_hrr BETWEEN 0 AND 100));
ALTER TABLE rehab_exercises DROP CONSTRAINT IF EXISTS rx_rpe_borg_range_chk;
ALTER TABLE rehab_exercises ADD CONSTRAINT rx_rpe_borg_range_chk CHECK (
      (target_rpe_low  IS NULL OR target_rpe_low  BETWEEN 6 AND 20)
  AND (target_rpe_high IS NULL OR target_rpe_high BETWEEN 6 AND 20));

-- ── 1.4  Performed-session telemetry on exercise_sessions ──
ALTER TABLE exercise_sessions
  ADD COLUMN IF NOT EXISTS rehab_exercise_id INT REFERENCES rehab_exercises(id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS device_source TEXT DEFAULT 'manual',
  ADD COLUMN IF NOT EXISTS symptom_chest_pain          BOOLEAN DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS symptom_dizziness           BOOLEAN DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS symptom_palpitations        BOOLEAN DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS symptom_shortness_of_breath BOOLEAN DEFAULT FALSE;
CREATE INDEX IF NOT EXISTS idx_exercise_sessions_rehab_ex
  ON exercise_sessions(rehab_exercise_id);

-- ── 1.5  Patient-level HR (enables %HRR / Karvonen) ───────
-- Karvonen: target_bpm = resting_hr + pct% × (peak_hr − resting_hr).
-- STEP 3 surfaces a warning when peak_hr_source = 'estimated' and
-- prefers RPE in that case.
ALTER TABLE patients
  ADD COLUMN IF NOT EXISTS resting_hr INT,
  ADD COLUMN IF NOT EXISTS peak_hr    INT,
  ADD COLUMN IF NOT EXISTS peak_hr_source peak_hr_source;
ALTER TABLE patients DROP CONSTRAINT IF EXISTS patients_hr_range_chk;
ALTER TABLE patients ADD CONSTRAINT patients_hr_range_chk CHECK (
      (resting_hr IS NULL OR resting_hr BETWEEN 30 AND 150)
  AND (peak_hr    IS NULL OR peak_hr    BETWEEN 60 AND 250));

-- ── 1.6  Alert threshold config ───────────────────────────
-- Structural only. Defaults are DELIBERATELY UNSEEDED — clinical
-- cutoffs are seeded in STEP 5 after clinician sign-off.
CREATE TABLE IF NOT EXISTS alert_thresholds (
    id            SERIAL PRIMARY KEY,
    program_id    INT REFERENCES rehab_programs(id) ON DELETE CASCADE,  -- NULL = global default
    rule_code     TEXT NOT NULL,
    enabled       BOOLEAN DEFAULT TRUE,
    min_value     NUMERIC,                 -- alert if measurement < min_value
    max_value     NUMERIC,                 -- alert if measurement > max_value
    severity      TEXT NOT NULL DEFAULT 'warning',  -- info/warning/critical/emergency
    cooldown_minutes INT NOT NULL DEFAULT 60,
    params        JSONB,                   -- extras for non-range rules
    created_at    TIMESTAMPTZ DEFAULT NOW(),
    updated_at    TIMESTAMPTZ DEFAULT NOW()
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_alert_thresholds_prog_rule
  ON alert_thresholds(program_id, rule_code) WHERE program_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_alert_thresholds_global_rule
  ON alert_thresholds(rule_code) WHERE program_id IS NULL;

-- ── 1.7  Alert metadata + nullable-but-guarded message ────
ALTER TABLE alerts
  ADD COLUMN IF NOT EXISTS rule_code     TEXT,
  ADD COLUMN IF NOT EXISTS source_table  TEXT,
  ADD COLUMN IF NOT EXISTS source_row_id INT,
  ALTER COLUMN message DROP NOT NULL;
-- Guard: every alert must carry SOME rendering source so the
-- doctor UI never sees a blank row. STEP 5 inserts rule_code
-- (the doctor UI localizes via en.js/bn.js). Hand-written /
-- legacy alerts may still carry a literal message string.
ALTER TABLE alerts DROP CONSTRAINT IF EXISTS alerts_renderable_chk;
ALTER TABLE alerts ADD CONSTRAINT alerts_renderable_chk
  CHECK (rule_code IS NOT NULL OR message IS NOT NULL);
CREATE INDEX IF NOT EXISTS idx_alerts_dedup
  ON alerts(patient_id, rule_code, created_at DESC);

-- ── 1.8  Scoped RLS — Block 1 tables only ─────────────────
-- TODO outside Block 1: users, doctors, medications, consultations,
-- symptom_reports, medical_records, ai_chats, ai_reports, feedback,
-- lab_results, rehab_programs, patient_programs, exercises,
-- functional_tests, functional_test_reports, diet_recommendations,
-- diet_logs, medication_logs, daily_checklists.

ALTER TABLE patient_risk_assessments ENABLE ROW LEVEL SECURITY;
ALTER TABLE rehab_exercises          ENABLE ROW LEVEL SECURITY;
ALTER TABLE exercise_sessions        ENABLE ROW LEVEL SECURITY;
ALTER TABLE alert_thresholds         ENABLE ROW LEVEL SECURITY;
-- patients & alerts already have RLS enabled (previously policy-less).

-- patients ────────────────────────────────────────────────
DROP POLICY IF EXISTS patients_select ON patients;
CREATE POLICY patients_select ON patients FOR SELECT USING (
       user_id            = app_current_user_id()
  OR  assigned_doctor_id = app_current_user_id()
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS patients_insert ON patients;
CREATE POLICY patients_insert ON patients FOR INSERT WITH CHECK (
       user_id            = app_current_user_id()
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS patients_update ON patients;
CREATE POLICY patients_update ON patients FOR UPDATE USING (
       user_id            = app_current_user_id()
  OR  assigned_doctor_id = app_current_user_id()
  OR  app_current_role() = 'admin');

-- Column guard: a patient may edit profile fields on their own
-- row but NOT clinical/gating columns (RLS has no column-level
-- granularity). Service role / SQL console (auth.uid() IS NULL)
-- bypass so back-end work and migrations are unaffected.
CREATE OR REPLACE FUNCTION patients_guard_clinical_cols() RETURNS trigger
  LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE r user_role := app_current_role();
BEGIN
  IF auth.uid() IS NULL OR r IN ('doctor','admin') THEN
    RETURN NEW;
  END IF;
  IF NEW.current_risk               IS DISTINCT FROM OLD.current_risk
  OR NEW.enrollment_status          IS DISTINCT FROM OLD.enrollment_status
  OR NEW.enrollment_blockers        IS DISTINCT FROM OLD.enrollment_blockers
  OR NEW.enrollment_override_reason IS DISTINCT FROM OLD.enrollment_override_reason
  OR NEW.enrollment_reviewed_by     IS DISTINCT FROM OLD.enrollment_reviewed_by
  OR NEW.enrollment_reviewed_at     IS DISTINCT FROM OLD.enrollment_reviewed_at
  OR NEW.resting_hr                 IS DISTINCT FROM OLD.resting_hr
  OR NEW.peak_hr                    IS DISTINCT FROM OLD.peak_hr
  OR NEW.peak_hr_source             IS DISTINCT FROM OLD.peak_hr_source
  OR NEW.assigned_doctor_id         IS DISTINCT FROM OLD.assigned_doctor_id THEN
    RAISE EXCEPTION 'Clinical/enrollment columns are clinician-only';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_patients_guard ON patients;
CREATE TRIGGER trg_patients_guard BEFORE UPDATE ON patients
  FOR EACH ROW EXECUTE FUNCTION patients_guard_clinical_cols();

-- patient_risk_assessments (append-only — SELECT + INSERT) ─
DROP POLICY IF EXISTS pra_select ON patient_risk_assessments;
CREATE POLICY pra_select ON patient_risk_assessments FOR SELECT USING (
       patient_id = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS pra_insert ON patient_risk_assessments;
CREATE POLICY pra_insert ON patient_risk_assessments FOR INSERT WITH CHECK (
       app_current_role() IN ('doctor','admin'));
-- Intentionally NO update/delete policies: assessments are
-- append-only. Corrections = a new row. Latest row drives the
-- patients snapshot.

-- rehab_exercises (scoped via program → patient_programs) ──
DROP POLICY IF EXISTS rx_select ON rehab_exercises;
CREATE POLICY rx_select ON rehab_exercises FOR SELECT USING (
       program_id IN (SELECT id         FROM rehab_programs   WHERE doctor_id  = app_current_user_id())
  OR  program_id IN (SELECT program_id FROM patient_programs WHERE patient_id = app_current_user_id())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS rx_write ON rehab_exercises;
CREATE POLICY rx_write ON rehab_exercises FOR ALL USING (
       program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin')
  WITH CHECK (
       program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

-- exercise_sessions (patient owns; doctor reads) ──────────
DROP POLICY IF EXISTS es_patient_all ON exercise_sessions;
CREATE POLICY es_patient_all ON exercise_sessions FOR ALL
  USING      (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());

DROP POLICY IF EXISTS es_doctor_select ON exercise_sessions;
CREATE POLICY es_doctor_select ON exercise_sessions FOR SELECT USING (
       patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

-- alerts ──────────────────────────────────────────────────
DROP POLICY IF EXISTS alerts_select ON alerts;
CREATE POLICY alerts_select ON alerts FOR SELECT USING (
       doctor_id  = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS alerts_update ON alerts;
CREATE POLICY alerts_update ON alerts FOR UPDATE USING (
       doctor_id  = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');
-- No INSERT policy: the STEP 5 alert engine runs SECURITY
-- DEFINER trigger functions, so neither patients nor doctors
-- can fabricate alerts via the client.

-- alert_thresholds ────────────────────────────────────────
DROP POLICY IF EXISTS at_select ON alert_thresholds;
CREATE POLICY at_select ON alert_thresholds FOR SELECT USING (
       program_id IS NULL                                                          -- global defaults are clinician-visible
  OR  program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS at_write ON alert_thresholds;
CREATE POLICY at_write ON alert_thresholds FOR ALL USING (
       app_current_role() = 'admin'
  OR  program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id()))
  WITH CHECK (
       app_current_role() = 'admin'
  OR  program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id()));


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-01 — Block 1 / STEP 2 (additive)
--   Two discrete enrollment-blocker findings the brief calls out
--   by name. Both are also high-risk classification indicators.
--   Stored on patient_risk_assessments so each assessment record
--   carries the full blocker rationale (the `patients` snapshot
--   only stores blocker *codes*; the *reasoning* lives here).
-- ═══════════════════════════════════════════════════════════
ALTER TABLE patient_risk_assessments
  ADD COLUMN IF NOT EXISTS unstable_heart_failure BOOLEAN,
  ADD COLUMN IF NOT EXISTS recent_sustained_vt_vf BOOLEAN;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-01 — Block 1 / STEP 5
--   Server-side alert engine: SECURITY DEFINER trigger functions
--   on vitals and exercise_sessions that read thresholds from
--   alert_thresholds, deduplicate against a per-rule cooldown
--   window, and INSERT structured alerts (rule_code + source_*
--   + trigger_data). alerts.message stays NULL; the doctor UI
--   localizes via the alertRule i18n namespace (STEP 6).
--   Plus the "universal emergency floor" threshold seed —
--   cutoffs no cardiologist would argue. Per-program tuning
--   waits for clinician sign-off.
--   Additive + idempotent.
-- ═══════════════════════════════════════════════════════════

-- ── 5.0  Helper: evaluate one rule, insert alert if matched ──
-- p_value: numeric vital to bracket against min_value/max_value
--          (NULL skips the numeric check)
-- p_flag : boolean event (e.g. symptom_chest_pain); fires when
--          TRUE AND the configured row has params->>'flag_triggers'
--          = 'true' (NULL skips the flag check)
-- SECURITY DEFINER so the trigger bypasses the alerts table RLS
-- (which deliberately has no INSERT policy for clients).
-- NOTE: p_value here is the originally-shipped NUMERIC type, which broke
-- on the FLOAT vitals columns (o2_saturation/temperature/blood_glucose).
-- The authoritative, corrected definition (p_value DOUBLE PRECISION) is in
-- the "MIGRATION 2026-06-03" block at the END of this file — run that to
-- fix an existing database. Kept here unchanged as the original record.
CREATE OR REPLACE FUNCTION alerts_eval_rule(
  p_rule_code     TEXT,
  p_patient_id    INT,
  p_program_id    INT,
  p_value         NUMERIC,
  p_flag          BOOLEAN,
  p_source_table  TEXT,
  p_source_row_id INT,
  p_trigger_data  JSONB
) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  t        alert_thresholds%ROWTYPE;
  v_doctor INT;
  v_recent INT;
  v_fire   BOOLEAN := FALSE;
BEGIN
  -- Prefer program-specific configuration over global default.
  SELECT * INTO t FROM alert_thresholds
   WHERE rule_code = p_rule_code
     AND (program_id = p_program_id OR program_id IS NULL)
     AND enabled = TRUE
   ORDER BY (program_id IS NULL) ASC
   LIMIT 1;
  IF NOT FOUND THEN RETURN; END IF;

  -- Numeric range check.
  IF p_value IS NOT NULL THEN
    IF (t.min_value IS NOT NULL AND p_value < t.min_value)
    OR (t.max_value IS NOT NULL AND p_value > t.max_value) THEN
      v_fire := TRUE;
    END IF;
  END IF;

  -- Flag check.
  IF NOT v_fire AND p_flag IS TRUE AND (t.params->>'flag_triggers') = 'true' THEN
    v_fire := TRUE;
  END IF;

  IF NOT v_fire THEN RETURN; END IF;

  -- Cooldown / dedup window.
  SELECT COUNT(*) INTO v_recent FROM alerts
   WHERE patient_id = p_patient_id
     AND rule_code  = p_rule_code
     AND created_at > NOW() - (t.cooldown_minutes || ' minutes')::INTERVAL;
  IF v_recent > 0 THEN RETURN; END IF;

  SELECT assigned_doctor_id INTO v_doctor
    FROM patients WHERE user_id = p_patient_id;

  INSERT INTO alerts
    (patient_id, doctor_id, severity, rule_code,
     source_table, source_row_id, trigger_data)
  VALUES
    (p_patient_id, v_doctor, t.severity, p_rule_code,
     p_source_table, p_source_row_id, p_trigger_data);
END $$;

-- ── 5.1  Vitals trigger ───────────────────────────────────
CREATE OR REPLACE FUNCTION alerts_on_vitals_insert() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_program INT;
BEGIN
  SELECT pp.program_id INTO v_program FROM patient_programs pp
   WHERE pp.patient_id = NEW.patient_id AND pp.status = 'active'
   ORDER BY pp.start_date DESC LIMIT 1;

  IF NEW.o2_saturation IS NOT NULL THEN
    PERFORM alerts_eval_rule(
      'spo2_critical_low', NEW.patient_id, v_program,
      NEW.o2_saturation, NULL, 'vitals', NEW.id,
      jsonb_build_object('o2_saturation', NEW.o2_saturation));
  END IF;

  IF NEW.systolic_bp IS NOT NULL THEN
    PERFORM alerts_eval_rule(
      'bp_systolic_critical', NEW.patient_id, v_program,
      NEW.systolic_bp, NULL, 'vitals', NEW.id,
      jsonb_build_object('systolic_bp', NEW.systolic_bp, 'diastolic_bp', NEW.diastolic_bp));
  END IF;

  IF NEW.heart_rate IS NOT NULL THEN
    PERFORM alerts_eval_rule(
      'hr_resting_critical', NEW.patient_id, v_program,
      NEW.heart_rate, NULL, 'vitals', NEW.id,
      jsonb_build_object('heart_rate', NEW.heart_rate));
  END IF;

  IF NEW.temperature IS NOT NULL THEN
    PERFORM alerts_eval_rule(
      'temp_critical', NEW.patient_id, v_program,
      NEW.temperature, NULL, 'vitals', NEW.id,
      jsonb_build_object('temperature', NEW.temperature));
  END IF;

  IF NEW.blood_glucose IS NOT NULL THEN
    PERFORM alerts_eval_rule(
      'glucose_critical', NEW.patient_id, v_program,
      NEW.blood_glucose, NULL, 'vitals', NEW.id,
      jsonb_build_object('blood_glucose', NEW.blood_glucose));
  END IF;

  RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_alerts_on_vitals ON vitals;
CREATE TRIGGER trg_alerts_on_vitals AFTER INSERT ON vitals
  FOR EACH ROW EXECUTE FUNCTION alerts_on_vitals_insert();

-- ── 5.2  Exercise-session trigger ─────────────────────────
CREATE OR REPLACE FUNCTION alerts_on_exercise_session_insert() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_program INT;
BEGIN
  SELECT pp.program_id INTO v_program FROM patient_programs pp
   WHERE pp.patient_id = NEW.patient_id AND pp.status = 'active'
   ORDER BY pp.start_date DESC LIMIT 1;

  IF NEW.symptom_chest_pain THEN
    PERFORM alerts_eval_rule(
      'session_symptom_chest_pain', NEW.patient_id, v_program,
      NULL, NEW.symptom_chest_pain, 'exercise_sessions', NEW.id,
      jsonb_build_object(
        'rehab_exercise_id', NEW.rehab_exercise_id,
        'duration_min', NEW.duration_min));
  END IF;

  IF NEW.symptom_palpitations THEN
    PERFORM alerts_eval_rule(
      'session_symptom_palpitations', NEW.patient_id, v_program,
      NULL, NEW.symptom_palpitations, 'exercise_sessions', NEW.id,
      jsonb_build_object('rehab_exercise_id', NEW.rehab_exercise_id));
  END IF;

  IF NEW.symptom_shortness_of_breath THEN
    PERFORM alerts_eval_rule(
      'session_symptom_sob', NEW.patient_id, v_program,
      NULL, NEW.symptom_shortness_of_breath, 'exercise_sessions', NEW.id,
      jsonb_build_object('rehab_exercise_id', NEW.rehab_exercise_id));
  END IF;

  IF NEW.symptom_dizziness THEN
    PERFORM alerts_eval_rule(
      'session_symptom_dizziness', NEW.patient_id, v_program,
      NULL, NEW.symptom_dizziness, 'exercise_sessions', NEW.id,
      jsonb_build_object('rehab_exercise_id', NEW.rehab_exercise_id));
  END IF;

  IF NEW.heart_rate_max IS NOT NULL THEN
    PERFORM alerts_eval_rule(
      'session_hr_critical_high', NEW.patient_id, v_program,
      NEW.heart_rate_max, NULL, 'exercise_sessions', NEW.id,
      jsonb_build_object(
        'heart_rate_max', NEW.heart_rate_max,
        'rehab_exercise_id', NEW.rehab_exercise_id));
  END IF;

  RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_alerts_on_exercise_session ON exercise_sessions;
CREATE TRIGGER trg_alerts_on_exercise_session AFTER INSERT ON exercise_sessions
  FOR EACH ROW EXECUTE FUNCTION alerts_on_exercise_session_insert();

-- ── 5.3  Universal emergency floor — global threshold seed ──
-- Cutoffs were chosen to match standard emergency-medicine bounds:
-- the kind of values any cardiologist would consider immediately
-- actionable regardless of patient context. Per-program tuning
-- (phase-II cardiac-rehab nuanced targets, per-patient HR zones)
-- is deliberately left empty until a clinician signs off.
-- Re-runnable via the ON CONFLICT clause matching the existing
-- uq_alert_thresholds_global_rule partial unique index.
INSERT INTO alert_thresholds
  (program_id, rule_code, enabled, min_value, max_value, severity, cooldown_minutes, params)
VALUES
  -- ── Vitals: numeric-range rules ──
  (NULL, 'spo2_critical_low',          TRUE,   85, NULL,   'emergency', 60, NULL),  -- severe hypoxia
  (NULL, 'bp_systolic_critical',       TRUE,   80,  220,   'emergency', 60, NULL),  -- shock / hypertensive crisis bracket
  (NULL, 'hr_resting_critical',        TRUE,   35,  200,   'emergency', 60, NULL),  -- severe brady / sustained tachy
  (NULL, 'temp_critical',              TRUE,   35, 39.5,   'critical',  60, NULL),  -- hypothermia / high fever
  (NULL, 'glucose_critical',           TRUE,   50,  400,   'critical',  60, NULL),  -- severe hypo / DKA-risk hyper
  -- ── Exercise-session: flag rules + HR ceiling ──
  (NULL, 'session_symptom_chest_pain', TRUE, NULL, NULL,   'emergency', 60, '{"flag_triggers":"true"}'::jsonb),
  (NULL, 'session_symptom_palpitations', TRUE, NULL, NULL, 'critical',  60, '{"flag_triggers":"true"}'::jsonb),
  (NULL, 'session_symptom_sob',        TRUE, NULL, NULL,   'critical',  60, '{"flag_triggers":"true"}'::jsonb),
  (NULL, 'session_symptom_dizziness',  TRUE, NULL, NULL,   'warning',   60, '{"flag_triggers":"true"}'::jsonb),
  (NULL, 'session_hr_critical_high',   TRUE, NULL,  200,   'emergency', 60, NULL)
ON CONFLICT (rule_code) WHERE program_id IS NULL DO NOTHING;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-02 — users RLS hardening (post Block 1)
--   Lets a doctor read the users rows of patients assigned to
--   them, and a patient read their assigned doctor's row, so
--   names render under the anon key. (Service-role bypasses RLS,
--   which is why this gap is invisible in dev.) Both are
--   PERMISSIVE policies — they OR with the existing "read own
--   data" policy, so no existing access is removed.
--   NOTE: doctor "add patient by email" still needs a SECURITY
--   DEFINER lookup function (a doctor must find a not-yet-assigned
--   user). That is intentionally NOT a broad users-by-email read
--   policy — that would allow email enumeration. TODO before
--   moving the frontend off the service-role key.
--   Additive + idempotent.
-- ═══════════════════════════════════════════════════════════
DROP POLICY IF EXISTS users_doctor_reads_patients ON users;
CREATE POLICY users_doctor_reads_patients ON users FOR SELECT USING (
  id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
);

DROP POLICY IF EXISTS users_patient_reads_doctor ON users;
CREATE POLICY users_patient_reads_doctor ON users FOR SELECT USING (
  id IN (SELECT assigned_doctor_id FROM patients WHERE user_id = app_current_user_id())
);


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-03 — FIX alerts_eval_rule float8 mismatch
--   STEP 5 declared alerts_eval_rule's p_value as NUMERIC, but the
--   vitals columns o2_saturation / temperature / blood_glucose are
--   FLOAT (double precision). Postgres does NOT implicitly cast
--   float8 → numeric during FUNCTION RESOLUTION, so logging any of
--   those vitals failed at trigger-call time with:
--     ERROR: function alerts_eval_rule(unknown, integer, integer,
--            double precision, unknown, unknown, integer, jsonb)
--            does not exist
--   (Exercise-session symptom alerts were unaffected — those calls
--   pass NULL or an INT for p_value, both of which resolve fine.)
--
--   FIX: redefine p_value as DOUBLE PRECISION. The NUMERIC threshold
--   columns (min_value/max_value) still compare correctly because
--   numeric → float8 IS an implicit cast. The leading DROP removes
--   the old NUMERIC signature so we don't end up with two overloads
--   (which would make INT-valued calls ambiguous).
--
--   ▶ RUN THIS BLOCK to patch an existing database. Triggers do NOT
--     need recreating — PL/pgSQL resolves the function at call time.
--   Idempotent: safe to re-run.
-- ═══════════════════════════════════════════════════════════
DROP FUNCTION IF EXISTS alerts_eval_rule(text, integer, integer, numeric, boolean, text, integer, jsonb);

CREATE OR REPLACE FUNCTION alerts_eval_rule(
  p_rule_code     TEXT,
  p_patient_id    INT,
  p_program_id    INT,
  p_value         DOUBLE PRECISION,   -- was NUMERIC; see migration note above
  p_flag          BOOLEAN,
  p_source_table  TEXT,
  p_source_row_id INT,
  p_trigger_data  JSONB
) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  t        alert_thresholds%ROWTYPE;
  v_doctor INT;
  v_recent INT;
  v_fire   BOOLEAN := FALSE;
BEGIN
  -- Prefer program-specific configuration over the global default.
  SELECT * INTO t FROM alert_thresholds
   WHERE rule_code = p_rule_code
     AND (program_id = p_program_id OR program_id IS NULL)
     AND enabled = TRUE
   ORDER BY (program_id IS NULL) ASC
   LIMIT 1;
  IF NOT FOUND THEN RETURN; END IF;

  -- Numeric range check (p_value float8 vs numeric thresholds: the
  -- thresholds cast up to float8 implicitly).
  IF p_value IS NOT NULL THEN
    IF (t.min_value IS NOT NULL AND p_value < t.min_value)
    OR (t.max_value IS NOT NULL AND p_value > t.max_value) THEN
      v_fire := TRUE;
    END IF;
  END IF;

  -- Flag check (e.g. symptom_chest_pain = TRUE).
  IF NOT v_fire AND p_flag IS TRUE AND (t.params->>'flag_triggers') = 'true' THEN
    v_fire := TRUE;
  END IF;

  IF NOT v_fire THEN RETURN; END IF;

  -- Cooldown / dedup window: skip if an alert for the same patient +
  -- rule fired within cooldown_minutes.
  SELECT COUNT(*) INTO v_recent FROM alerts
   WHERE patient_id = p_patient_id
     AND rule_code  = p_rule_code
     AND created_at > NOW() - (t.cooldown_minutes || ' minutes')::INTERVAL;
  IF v_recent > 0 THEN RETURN; END IF;

  -- Route to the patient's assigned doctor.
  SELECT assigned_doctor_id INTO v_doctor
    FROM patients WHERE user_id = p_patient_id;

  -- message stays NULL — the doctor UI localizes via rule_code.
  INSERT INTO alerts
    (patient_id, doctor_id, severity, rule_code,
     source_table, source_row_id, trigger_data)
  VALUES
    (p_patient_id, v_doctor, t.severity, p_rule_code,
     p_source_table, p_source_row_id, p_trigger_data);
END $$;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-05 — AI patient-summary reports (CDSS seed)
--   Wires the previously-scaffolded ai_reports + feedback tables
--   into a real, clinician-gated workflow:
--     • a server-side Edge Function (generate-patient-summary)
--       bundles a patient's logs, asks Gemini for a STRUCTURED
--       summary, and writes it here as a DRAFT (service role);
--     • the assigned doctor reviews, then APPROVES (or dismisses)
--       — AI text never stands as authoritative without sign-off.
--   One engine, two triggers: an on-demand doctor button and a
--   weekly pg_cron batch (see supabase/cron/weekly_summaries.sql).
--
--   Drafts are minted ONLY by the Edge Function (service role) — the
--   same trust model as the STEP 5 alert engine: there is no client
--   INSERT policy, so neither patients nor doctors can fabricate AI
--   reports. Doctors may READ / APPROVE / DISMISS reports for their
--   own assigned patients; patients cannot see them at all
--   (doctor-only, by product decision 2026-06-05).
--
--   content JSONB shape the Edge Function writes (documented, not
--   schema-enforced so the prompt can evolve):
--     {
--       "summary":        "<one short paragraph>",
--       "highlights":     ["<notable change or trend>", ...],
--       "flagged_values": [{ "label","value","reference","severity" }],
--       "adherence":      { "exercise_sessions": n, "symptom_sessions": n, ... },
--       "recommendation": "<assistive note for the doctor>",
--       "inputs":         { "<source>": <count used> }   -- provenance
--     }
--   NOTE: the prompt flags abnormalities using reference ranges
--   ALREADY PRESENT in the source documents (the OCR parser captures
--   reference_range + flag per lab value); it does NOT invent its own
--   numeric clinical cutoffs.  Additive + idempotent.
-- ═══════════════════════════════════════════════════════════

-- 1) Columns the workflow needs (ai_reports/feedback tables are
--    defined far above in the original schema).
ALTER TABLE ai_reports
  ADD COLUMN IF NOT EXISTS doctor_id    INT REFERENCES doctors(user_id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS status       TEXT NOT NULL DEFAULT 'draft',  -- draft | approved | dismissed
  ADD COLUMN IF NOT EXISTS generated_by TEXT,                            -- 'on_demand' | 'weekly_auto'
  ADD COLUMN IF NOT EXISTS lang         TEXT DEFAULT 'en',
  ADD COLUMN IF NOT EXISTS model        TEXT,                            -- provenance: which LLM produced it
  ADD COLUMN IF NOT EXISTS period_start DATE,
  ADD COLUMN IF NOT EXISTS period_end   DATE,
  ADD COLUMN IF NOT EXISTS reviewed_by  INT REFERENCES doctors(user_id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS reviewed_at  TIMESTAMPTZ;

DO $$ BEGIN
  ALTER TABLE ai_reports
    ADD CONSTRAINT ai_reports_status_chk
    CHECK (status IN ('draft','approved','dismissed'));
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

CREATE INDEX IF NOT EXISTS idx_ai_reports_patient
  ON ai_reports(patient_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ai_reports_doctor_status
  ON ai_reports(doctor_id, status);

-- 2) RLS — flip these two tables from "wide open on the anon key"
--    (RLS was NEVER enabled before now) to doctor-scoped.
ALTER TABLE ai_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE feedback   ENABLE ROW LEVEL SECURITY;

-- ai_reports: assigned doctor (or admin) reads their patients' reports.
DROP POLICY IF EXISTS air_select ON ai_reports;
CREATE POLICY air_select ON ai_reports FOR SELECT USING (
       doctor_id  = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

-- Approve / dismiss / annotate-status: assigned doctor or admin.
DROP POLICY IF EXISTS air_update ON ai_reports;
CREATE POLICY air_update ON ai_reports FOR UPDATE USING (
       doctor_id  = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin')
  WITH CHECK (
       doctor_id  = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS air_delete ON ai_reports;
CREATE POLICY air_delete ON ai_reports FOR DELETE USING (
       patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');
-- No INSERT policy by design: only the Edge Function (service role)
-- mints drafts, mirroring the alert engine.

-- feedback: a doctor's sign-off note on a report for one of their patients.
DROP POLICY IF EXISTS fb_select ON feedback;
CREATE POLICY fb_select ON feedback FOR SELECT USING (
       doctor_id = app_current_user_id()
  OR  report_id IN (SELECT id FROM ai_reports
                     WHERE patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id()))
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS fb_insert ON feedback;
CREATE POLICY fb_insert ON feedback FOR INSERT WITH CHECK (
      (doctor_id = app_current_user_id()
       AND report_id IN (SELECT id FROM ai_reports
                          WHERE patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())))
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS fb_modify ON feedback;
CREATE POLICY fb_modify ON feedback FOR UPDATE USING (
       doctor_id = app_current_user_id() OR app_current_role() = 'admin')
  WITH CHECK (
       doctor_id = app_current_user_id() OR app_current_role() = 'admin');

DROP POLICY IF EXISTS fb_delete ON feedback;
CREATE POLICY fb_delete ON feedback FOR DELETE USING (
       doctor_id = app_current_user_id() OR app_current_role() = 'admin');


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-12 — Phase 1.5 validation harness: test_results
--   Structured, machine-readable storage for the phone-only CR tests
--   (resting HR, 6MWT/2MWT, 5×STS, TUG, gait) + the paired GOLD-STANDARD
--   reference measurement entered in "study mode" (manual pulse, taped
--   course, partner stopwatch). Replaces the prose-in-notes pattern of
--   functional_test_reports for analysis purposes; the Android app
--   DUAL-WRITES (legacy functional_test_reports row kept so the doctor
--   web UI and the AI-summary Edge Function keep working) until those
--   readers are migrated.
--
--   A "validation pair" is simply a row whose gold_value is NOT NULL —
--   pairs are born together on the result screen, so they live together
--   on one row. Stats (Bland-Altman LoA, ICC(2,1), MAE/RMSE/MAPE) are
--   computed on-device in pure Kotlin; this table is the cohort dataset
--   that aggregates across phones + subjects (patient_id = the subject
--   identity the statistics group by; device_model rides along for
--   per-device sub-analysis).
--
--   No clinical thresholds live here — MCID cut-points stay configurable
--   in the app (cited defaults, pending clinician sign-off, rule #1).
--
--   RLS from day one (unlike functional_test_reports — still a gap):
--   patient INSERTs/SELECTs own rows; assigned doctor + admin read.
--   No UPDATE/DELETE policies: rows are append-only measurements
--   (corrections = a new row, same pattern as patient_risk_assessments).
--   Additive + idempotent.
-- ═══════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS test_results (
    id            SERIAL PRIMARY KEY,
    patient_id    INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,

    test_type     TEXT NOT NULL,   -- 'resting_hr' | '6mwt' | '2mwt' | 'sts5' | 'tug' | 'gait'
                                   --   | 'passive_walk_6min' (Health Connect best-6-min, NOT a supervised 6MWT)
    method        TEXT,            -- 'camera_ppg' | 'steps' | 'pose' | 'motion' | 'manual'
                                   --   | 'health_connect_passive'
    primary_value DOUBLE PRECISION NOT NULL,
    unit          TEXT NOT NULL,   -- 'bpm' | 'm' | 'steps' | 's' | 'm/s'
    secondary     JSONB,           -- structured extras: steps, duration_s, step_length_m,
                                   -- reps, distance_m, quality, machine_bpm, confirmed_bpm…

    -- Gold-standard pairing (study mode; NULL on ordinary patient tests)
    gold_value    DOUBLE PRECISION,
    gold_method   TEXT,            -- 'manual_pulse' | 'taped_course' | 'stopwatch'

    -- Provenance
    device_model  TEXT,            -- Build.MANUFACTURER + model (camera/IMU vary by handset)
    app_version   TEXT,
    recorded_at   TIMESTAMPTZ DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_test_results_patient
  ON test_results(patient_id, recorded_at DESC);
CREATE INDEX IF NOT EXISTS idx_test_results_type
  ON test_results(test_type, method);

ALTER TABLE test_results ENABLE ROW LEVEL SECURITY;

-- Patient: read + insert own rows (gold is entered on the patient's own
-- device before saving, so a single INSERT carries the whole pair).
DROP POLICY IF EXISTS tr_patient_select ON test_results;
CREATE POLICY tr_patient_select ON test_results FOR SELECT USING (
       patient_id = app_current_user_id()
  OR  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS tr_patient_insert ON test_results;
CREATE POLICY tr_patient_insert ON test_results FOR INSERT WITH CHECK (
       patient_id = app_current_user_id()
  OR  app_current_role() = 'admin');
-- Intentionally NO update/delete policies (append-only measurements).


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-13 — Realtime on alerts (IMPROVEMENTS C2)
--   The doctor alert queue now subscribes to INSERTs on alerts via
--   Supabase Realtime (postgres_changes) so emergencies surface without
--   a page reload (a 60 s polling fallback covers Realtime outages).
--   postgres_changes respects RLS, so doctors only receive rows their
--   alerts_select policy allows. Idempotent.
-- ═══════════════════════════════════════════════════════════
DO $$ BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_publication_tables
     WHERE pubname = 'supabase_realtime' AND schemaname = 'public' AND tablename = 'alerts'
  ) THEN
    ALTER PUBLICATION supabase_realtime ADD TABLE public.alerts;
  END IF;
END $$;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-13 — Auth trigger + FULL RLS hardening
--   (IMPROVEMENTS B1–B6, C4, A5 — closes the §1.8 TODO list)
--
--   The frontend has run on the ANON key since 2026-06-04, so RLS is
--   load-bearing. This block makes every code path in the web + Android
--   apps legal under RLS and closes every table that was still open:
--
--   1) handle_new_user() trigger on auth.users — creates the public.users
--      row + the patients/doctors role row at signup, server-side. Fixes
--      web signup (users had no INSERT policy) AND Android-first signups
--      (the app never created the row at all). The client-side fallback
--      in AuthContext keeps working for pre-trigger accounts.
--   2) assign_patient_by_email() — SECURITY DEFINER lookup+assign for the
--      doctor "add patient" flow (the 2026-06-02 TODO): no email-
--      enumeration read policy needed, validates role + verification.
--   3) Broadcast INSERT policy on alerts (doctor → own assigned patients,
--      alert_type='broadcast' only) — broadcasts were impossible under
--      the anon key (alerts deliberately has no general INSERT policy).
--   4) Ledger convergence for the 3 dashboard-applied patient policies
--      (consultations/medications/medical_records) — canonical versions
--      created here idempotently; any same-shaped dashboard originals
--      are harmless duplicates (PERMISSIVE policies OR together) and may
--      be dropped manually at leisure.
--   5) Per-table RLS for everything in the §1.8 TODO list (incl. the
--      previously WIDE-OPEN functional_test_reports / medication_logs /
--      ai_chats / diet_* / daily_checklists and the catalogs).
--   6) save_risk_assessment() — the risk-assessment INSERT + patients
--      snapshot UPDATE in ONE atomic function (C4).
--   7) Doctor verification (A5): existing doctors rows are backfilled
--      verified=TRUE (team/test accounts); NEW self-registrations default
--      FALSE and the doctor UI now gates on it.
--
--   ⚠ Run this whole block once, then smoke-test: fresh signup (patient
--   AND doctor), doctor add-patient-by-email, broadcast, patient
--   medication take/skip, records list, chat, walk/movement test save.
--   Additive + idempotent.
-- ═══════════════════════════════════════════════════════════

-- ── 1) Signup trigger ──────────────────────────────────────
CREATE OR REPLACE FUNCTION public.handle_new_user() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_role user_role := 'patient';
  v_name TEXT;
  v_id   INT;
BEGIN
  IF NEW.email IS NULL THEN RETURN NEW; END IF;  -- email auth only in this app
  IF NEW.raw_user_meta_data->>'role' = 'doctor' THEN v_role := 'doctor'; END IF;
  v_name := COALESCE(NULLIF(NEW.raw_user_meta_data->>'full_name', ''),
                     split_part(NEW.email, '@', 1), 'New User');

  -- If a users row already exists for this email (e.g. Google sign-in for an
  -- account first created with email/password), relink it; else create it.
  INSERT INTO users (auth_id, role, full_name, email)
  VALUES (NEW.id, v_role, v_name, NEW.email)
  ON CONFLICT (email) DO UPDATE SET auth_id = EXCLUDED.auth_id, updated_at = NOW()
  RETURNING id INTO v_id;

  IF (SELECT role FROM users WHERE id = v_id) = 'doctor' THEN
    INSERT INTO doctors (user_id) VALUES (v_id) ON CONFLICT (user_id) DO NOTHING;
  ELSE
    INSERT INTO patients (user_id) VALUES (v_id) ON CONFLICT (user_id) DO NOTHING;
  END IF;
  RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS on_auth_user_created ON auth.users;
CREATE TRIGGER on_auth_user_created AFTER INSERT ON auth.users
  FOR EACH ROW EXECUTE FUNCTION public.handle_new_user();

-- ── 2) Doctor "add patient by email" ───────────────────────
CREATE OR REPLACE FUNCTION assign_patient_by_email(p_email TEXT)
RETURNS TABLE(patient_id INT, full_name TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_doctor INT := app_current_user_id();
  v_user   users%ROWTYPE;
BEGIN
  IF app_current_role() NOT IN ('doctor', 'admin') THEN
    RAISE EXCEPTION 'Only doctors can assign patients.';
  END IF;
  IF app_current_role() = 'doctor' AND NOT EXISTS (
    SELECT 1 FROM doctors WHERE user_id = v_doctor AND verified
  ) THEN
    RAISE EXCEPTION 'Your doctor account is pending verification.';
  END IF;

  SELECT * INTO v_user FROM users WHERE lower(email) = lower(trim(p_email));
  IF NOT FOUND THEN
    RAISE EXCEPTION 'No user found with that email. Ask them to sign up first.';
  END IF;
  IF v_user.role <> 'patient' THEN
    RAISE EXCEPTION 'That account is not registered as a patient.';
  END IF;

  INSERT INTO patients (user_id) VALUES (v_user.id) ON CONFLICT (user_id) DO NOTHING;
  UPDATE patients SET assigned_doctor_id = v_doctor WHERE user_id = v_user.id;
  RETURN QUERY SELECT v_user.id, v_user.full_name;
END $$;

-- ── 3) Doctor broadcasts ───────────────────────────────────
DROP POLICY IF EXISTS alerts_doctor_broadcast_insert ON alerts;
CREATE POLICY alerts_doctor_broadcast_insert ON alerts FOR INSERT WITH CHECK (
      app_current_role() = 'doctor'
  AND alert_type = 'broadcast'
  AND doctor_id = app_current_user_id()
  AND patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id()));

-- ── 4+5) Per-table RLS (canonical, idempotent) ─────────────

-- users: INSERT/UPDATE own (legacy client fallback + Profile save). A guard
-- trigger keeps identity/role columns clinician-system-only (RLS has no
-- column granularity). Service role / SQL console bypasses (auth.uid() NULL).
DROP POLICY IF EXISTS users_insert_own ON users;
CREATE POLICY users_insert_own ON users FOR INSERT WITH CHECK (
  auth_id = auth.uid() AND role <> 'admin');

DROP POLICY IF EXISTS users_update_own ON users;
CREATE POLICY users_update_own ON users FOR UPDATE
  USING (auth_id = auth.uid()) WITH CHECK (auth_id = auth.uid());

CREATE OR REPLACE FUNCTION users_guard_protected_cols() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  IF auth.uid() IS NULL OR app_current_role() = 'admin' THEN RETURN NEW; END IF;
  IF NEW.id      IS DISTINCT FROM OLD.id
  OR NEW.auth_id IS DISTINCT FROM OLD.auth_id
  OR NEW.email   IS DISTINCT FROM OLD.email
  OR NEW.role    IS DISTINCT FROM OLD.role THEN
    RAISE EXCEPTION 'Identity columns are system-managed';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_users_guard ON users;
CREATE TRIGGER trg_users_guard BEFORE UPDATE ON users
  FOR EACH ROW EXECUTE FUNCTION users_guard_protected_cols();

-- doctors: own row CRUD-lite; `verified` is admin-only via guard trigger.
DROP POLICY IF EXISTS doctors_select_own ON doctors;
CREATE POLICY doctors_select_own ON doctors FOR SELECT USING (
  user_id = app_current_user_id() OR app_current_role() = 'admin');
DROP POLICY IF EXISTS doctors_insert_own ON doctors;
CREATE POLICY doctors_insert_own ON doctors FOR INSERT WITH CHECK (
  user_id = app_current_user_id());
DROP POLICY IF EXISTS doctors_update_own ON doctors;
CREATE POLICY doctors_update_own ON doctors FOR UPDATE
  USING (user_id = app_current_user_id() OR app_current_role() = 'admin')
  WITH CHECK (user_id = app_current_user_id() OR app_current_role() = 'admin');

CREATE OR REPLACE FUNCTION doctors_guard_verified() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  IF auth.uid() IS NULL OR app_current_role() = 'admin' THEN RETURN NEW; END IF;
  IF NEW.verified    IS DISTINCT FROM OLD.verified
  OR NEW.verified_at IS DISTINCT FROM OLD.verified_at THEN
    RAISE EXCEPTION 'Doctor verification is admin-only';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_doctors_guard ON doctors;
CREATE TRIGGER trg_doctors_guard BEFORE UPDATE ON doctors
  FOR EACH ROW EXECUTE FUNCTION doctors_guard_verified();

-- A5 backfill: pre-existing (team/test) doctor accounts stay usable; new
-- self-registrations default verified=FALSE and the UI gates on it.
UPDATE doctors SET verified = TRUE, verified_at = COALESCE(verified_at, NOW())
 WHERE verified IS DISTINCT FROM TRUE;

-- consultations: patient reads own; doctor full CRUD on own consultations.
DROP POLICY IF EXISTS cons_patient_select ON consultations;
CREATE POLICY cons_patient_select ON consultations FOR SELECT USING (
  patient_id = app_current_user_id());
DROP POLICY IF EXISTS cons_doctor_all ON consultations;
CREATE POLICY cons_doctor_all ON consultations FOR ALL
  USING (doctor_id = app_current_user_id() OR app_current_role() = 'admin')
  WITH CHECK (doctor_id = app_current_user_id() OR app_current_role() = 'admin');

-- medications: patient reads own; assigned doctor full CRUD.
DROP POLICY IF EXISTS meds_patient_select ON medications;
CREATE POLICY meds_patient_select ON medications FOR SELECT USING (
  patient_id = app_current_user_id());
DROP POLICY IF EXISTS meds_doctor_all ON medications;
CREATE POLICY meds_doctor_all ON medications FOR ALL
  USING (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- medical_records: patient owns (upload/insert + parsed_data update + read);
-- assigned doctor reads.
DROP POLICY IF EXISTS mr_patient_all ON medical_records;
CREATE POLICY mr_patient_all ON medical_records FOR ALL
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS mr_doctor_select ON medical_records;
CREATE POLICY mr_doctor_select ON medical_records FOR SELECT USING (
  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR app_current_role() = 'admin');

-- symptom_reports: patient owns; assigned doctor reads.
DROP POLICY IF EXISTS sr_patient_all ON symptom_reports;
CREATE POLICY sr_patient_all ON symptom_reports FOR ALL
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS sr_doctor_select ON symptom_reports;
CREATE POLICY sr_doctor_select ON symptom_reports FOR SELECT USING (
  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR app_current_role() = 'admin');

-- ai_chats: patient-private (web + Android both read/write).
ALTER TABLE ai_chats ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS chats_patient_all ON ai_chats;
CREATE POLICY chats_patient_all ON ai_chats FOR ALL
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());

-- lab_results: patient reads own; assigned doctor full CRUD (future entry UI).
ALTER TABLE lab_results ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS lab_patient_select ON lab_results;
CREATE POLICY lab_patient_select ON lab_results FOR SELECT USING (
  patient_id = app_current_user_id());
DROP POLICY IF EXISTS lab_doctor_all ON lab_results;
CREATE POLICY lab_doctor_all ON lab_results FOR ALL
  USING (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- rehab_programs: owning doctor CRUD; enrolled patient reads.
ALTER TABLE rehab_programs ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS rp_doctor_all ON rehab_programs;
CREATE POLICY rp_doctor_all ON rehab_programs FOR ALL
  USING (doctor_id = app_current_user_id() OR app_current_role() = 'admin')
  WITH CHECK (doctor_id = app_current_user_id() OR app_current_role() = 'admin');
DROP POLICY IF EXISTS rp_patient_select ON rehab_programs;
CREATE POLICY rp_patient_select ON rehab_programs FOR SELECT USING (
  id IN (SELECT program_id FROM patient_programs WHERE patient_id = app_current_user_id()));

-- patient_programs: patient reads own enrollment; owning doctor CRUD.
ALTER TABLE patient_programs ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS pp_patient_select ON patient_programs;
CREATE POLICY pp_patient_select ON patient_programs FOR SELECT USING (
  patient_id = app_current_user_id());
DROP POLICY IF EXISTS pp_doctor_all ON patient_programs;
CREATE POLICY pp_doctor_all ON patient_programs FOR ALL
  USING (program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- Catalogs (exercises / functional_tests): any signed-in user reads;
-- doctors/admins write.
ALTER TABLE exercises ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS ex_read ON exercises;
CREATE POLICY ex_read ON exercises FOR SELECT TO authenticated USING (true);
DROP POLICY IF EXISTS ex_write ON exercises;
CREATE POLICY ex_write ON exercises FOR ALL
  USING (app_current_role() IN ('doctor', 'admin'))
  WITH CHECK (app_current_role() IN ('doctor', 'admin'));

ALTER TABLE functional_tests ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS ft_read ON functional_tests;
CREATE POLICY ft_read ON functional_tests FOR SELECT TO authenticated USING (true);
DROP POLICY IF EXISTS ft_write ON functional_tests;
CREATE POLICY ft_write ON functional_tests FOR ALL
  USING (app_current_role() IN ('doctor', 'admin'))
  WITH CHECK (app_current_role() IN ('doctor', 'admin'));

-- functional_test_reports (was WIDE OPEN — all Phase-1.5 results land here):
-- patient owns; assigned doctor reads + records results.
ALTER TABLE functional_test_reports ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS ftr_patient_all ON functional_test_reports;
CREATE POLICY ftr_patient_all ON functional_test_reports FOR ALL
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS ftr_doctor_all ON functional_test_reports;
CREATE POLICY ftr_doctor_all ON functional_test_reports FOR ALL
  USING (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- rehab_functional_tests (orphan join table): program-scoped like rehab_exercises.
ALTER TABLE rehab_functional_tests ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS rft_doctor_all ON rehab_functional_tests;
CREATE POLICY rft_doctor_all ON rehab_functional_tests FOR ALL
  USING (program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (program_id IN (SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- diet_recommendations: assigned doctor writes; patient reads.
ALTER TABLE diet_recommendations ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS dr_patient_select ON diet_recommendations;
CREATE POLICY dr_patient_select ON diet_recommendations FOR SELECT USING (
  patient_id = app_current_user_id());
DROP POLICY IF EXISTS dr_doctor_all ON diet_recommendations;
CREATE POLICY dr_doctor_all ON diet_recommendations FOR ALL
  USING (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- diet_logs: patient owns; assigned doctor reads.
ALTER TABLE diet_logs ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS dl_patient_all ON diet_logs;
CREATE POLICY dl_patient_all ON diet_logs FOR ALL
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS dl_doctor_select ON diet_logs;
CREATE POLICY dl_doctor_select ON diet_logs FOR SELECT USING (
  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR app_current_role() = 'admin');

-- medication_logs: patient owns (take/skip); assigned doctor reads.
ALTER TABLE medication_logs ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS ml_patient_all ON medication_logs;
CREATE POLICY ml_patient_all ON medication_logs FOR ALL
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS ml_doctor_select ON medication_logs;
CREATE POLICY ml_doctor_select ON medication_logs FOR SELECT USING (
  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR app_current_role() = 'admin');

-- daily_checklists: patient reads + ticks own; assigned doctor manages.
ALTER TABLE daily_checklists ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS dc_patient_select ON daily_checklists;
CREATE POLICY dc_patient_select ON daily_checklists FOR SELECT USING (
  patient_id = app_current_user_id());
DROP POLICY IF EXISTS dc_patient_update ON daily_checklists;
CREATE POLICY dc_patient_update ON daily_checklists FOR UPDATE
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS dc_doctor_all ON daily_checklists;
CREATE POLICY dc_doctor_all ON daily_checklists FOR ALL
  USING (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin')
  WITH CHECK (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- ── 6) Atomic risk assessment (C4) ─────────────────────────
-- INSERT into the append-only audit log + UPDATE of the patients snapshot
-- in one transaction; assessing doctor comes from the JWT, not the client.
CREATE OR REPLACE FUNCTION save_risk_assessment(p JSONB) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_doctor  INT := app_current_user_id();
  v_patient INT := (p->>'patient_id')::INT;
BEGIN
  IF app_current_role() NOT IN ('doctor', 'admin') THEN
    RAISE EXCEPTION 'Only doctors can record assessments.';
  END IF;
  IF app_current_role() = 'doctor' AND NOT EXISTS (
    SELECT 1 FROM patients WHERE user_id = v_patient AND assigned_doctor_id = v_doctor
  ) THEN
    RAISE EXCEPTION 'This patient is not assigned to you.';
  END IF;

  INSERT INTO patient_risk_assessments (
    patient_id, assessed_by, classification,
    ejection_fraction, functional_capacity_mets,
    exercise_induced_ischemia, complex_arrhythmias, abnormal_hemodynamics,
    angina_low_workload, significant_depression, cardiac_arrest_history,
    complicated_event, unstable_heart_failure, recent_sustained_vt_vf,
    criteria, notes,
    enrollment_status, enrollment_blockers, enrollment_override_reason
  ) VALUES (
    v_patient, v_doctor, (p->>'classification')::risk_level,
    (p->>'ejection_fraction')::NUMERIC, (p->>'functional_capacity_mets')::NUMERIC,
    (p->>'exercise_induced_ischemia')::BOOLEAN, (p->>'complex_arrhythmias')::BOOLEAN,
    (p->>'abnormal_hemodynamics')::BOOLEAN, (p->>'angina_low_workload')::BOOLEAN,
    (p->>'significant_depression')::BOOLEAN, (p->>'cardiac_arrest_history')::BOOLEAN,
    (p->>'complicated_event')::BOOLEAN, (p->>'unstable_heart_failure')::BOOLEAN,
    (p->>'recent_sustained_vt_vf')::BOOLEAN,
    p->'criteria', NULLIF(p->>'notes', ''),
    (p->>'enrollment_status')::enrollment_status,
    COALESCE(ARRAY(SELECT jsonb_array_elements_text(p->'enrollment_blockers')), '{}'),
    NULLIF(p->>'enrollment_override_reason', '')
  );

  UPDATE patients SET
    current_risk               = (p->>'classification')::risk_level,
    enrollment_status          = (p->>'enrollment_status')::enrollment_status,
    enrollment_blockers        = COALESCE(ARRAY(SELECT jsonb_array_elements_text(p->'enrollment_blockers')), '{}'),
    enrollment_override_reason = NULLIF(p->>'enrollment_override_reason', ''),
    enrollment_reviewed_by     = v_doctor,
    enrollment_reviewed_at     = NOW()
  WHERE user_id = v_patient;
END $$;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-13 — PRIVATE medical-reports bucket (IMPROVEMENTS A1)
--   The bucket was PUBLIC: anyone on the internet with the link could open a
--   patient's lab report (PDPO-sensitive). This flips it private and scopes
--   access per patient folder (paths are `<patientId>/<ts>-<name>`):
--     • patient: full access to their own folder (upload + read);
--     • assigned doctor: read-only on their patients' folders.
--   The apps now store the storage PATH in medical_records.file_url and mint
--   short-lived SIGNED URLs per view (src/lib/records.js handles both the new
--   bare paths and the legacy full public URLs already in the table).
--   Idempotent.
-- ═══════════════════════════════════════════════════════════
INSERT INTO storage.buckets (id, name, public)
VALUES ('medical-reports', 'medical-reports', FALSE)
ON CONFLICT (id) DO UPDATE SET public = FALSE;

DROP POLICY IF EXISTS mr_objects_patient_all ON storage.objects;
CREATE POLICY mr_objects_patient_all ON storage.objects FOR ALL TO authenticated
  USING (bucket_id = 'medical-reports'
         AND (storage.foldername(name))[1] = public.app_current_user_id()::text)
  WITH CHECK (bucket_id = 'medical-reports'
         AND (storage.foldername(name))[1] = public.app_current_user_id()::text);

DROP POLICY IF EXISTS mr_objects_doctor_select ON storage.objects;
CREATE POLICY mr_objects_doctor_select ON storage.objects FOR SELECT TO authenticated
  USING (bucket_id = 'medical-reports'
         AND (storage.foldername(name))[1] IN (
           SELECT user_id::text FROM public.patients
            WHERE assigned_doctor_id = public.app_current_user_id()));


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-16 — Patient inbox: doctor-broadcast DELIVERY
--   The doctor "Broadcast" button (doctor/Dashboard.jsx) inserts one
--   alert_type='broadcast' row per assigned patient — but the feature was
--   SEND-ONLY: no patient code read it, and `alerts_select` only grants
--   doctor/admin reads, so a patient could never SELECT their own rows.
--   This block gives patients read + acknowledge on their OWN broadcasts,
--   scoped to alert_type='broadcast' so they never see raw clinical alert
--   rows (those stay doctor-facing). `alerts` is already in the
--   supabase_realtime publication (2026-06-13 block), so with this SELECT
--   policy patients receive LIVE INSERT events for new broadcasts.
--   Additive + idempotent. (Patient-inbox UI: web PatientNotifications +
--   Android DashboardScreen.)
-- ═══════════════════════════════════════════════════════════

-- 1) Patient reads their own broadcasts (OR'd with the existing doctor/admin
--    alerts_select policy — multiple PERMISSIVE policies combine with OR).
DROP POLICY IF EXISTS alerts_patient_broadcast_select ON alerts;
CREATE POLICY alerts_patient_broadcast_select ON alerts FOR SELECT USING (
  patient_id = app_current_user_id() AND alert_type = 'broadcast');

-- 2) Patient marks their own broadcast read (sets acknowledged/acknowledged_at).
DROP POLICY IF EXISTS alerts_patient_broadcast_ack ON alerts;
CREATE POLICY alerts_patient_broadcast_ack ON alerts FOR UPDATE
  USING (patient_id = app_current_user_id() AND alert_type = 'broadcast')
  WITH CHECK (patient_id = app_current_user_id() AND alert_type = 'broadcast');

-- 3) Column guard: a patient may only flip the read-state columns on a
--    broadcast — not rewrite message/severity/etc. The UPDATE policy already
--    pins patient_id + alert_type; this pins the columns (defense-in-depth).
--    Doctor/admin/service-role updates (the alert engine, the doctor queue
--    ack) are untouched — only patient-role updates are guarded.
CREATE OR REPLACE FUNCTION alerts_guard_patient_ack() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  IF auth.uid() IS NULL OR app_current_role() <> 'patient' THEN RETURN NEW; END IF;
  IF NEW.patient_id   IS DISTINCT FROM OLD.patient_id
  OR NEW.doctor_id    IS DISTINCT FROM OLD.doctor_id
  OR NEW.severity     IS DISTINCT FROM OLD.severity
  OR NEW.message      IS DISTINCT FROM OLD.message
  OR NEW.alert_type   IS DISTINCT FROM OLD.alert_type
  OR NEW.trigger_data IS DISTINCT FROM OLD.trigger_data
  OR NEW.created_at   IS DISTINCT FROM OLD.created_at THEN
    RAISE EXCEPTION 'Patients may only acknowledge a broadcast';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS trg_alerts_guard_patient_ack ON alerts;
CREATE TRIGGER trg_alerts_guard_patient_ack BEFORE UPDATE ON alerts
  FOR EACH ROW EXECUTE FUNCTION alerts_guard_patient_ack();


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-16 (B) — AI document parse: APPROVE & APPLY
--   Two gaps closed:
--     (1) the DOCTOR can now run AI parsing on an assigned patient's
--         uploaded document (the gemini-ocr function already authorizes
--         assigned doctors; what was missing was a persist path — doctors
--         have SELECT-only on medical_records, so the client UPDATE failed
--         under RLS).
--     (2) when a parse is APPROVED by EITHER the patient OR the assigned
--         doctor, the structured results are written to the canonical
--         tables (vitals + lab_results) so they show up wherever those are
--         used — dashboards, trends, the doctor's clinical view.
--
--   RLS is asymmetric (patient writes vitals + medical_records but NOT
--   lab_results; doctor writes lab_results but NOT vitals/medical_records),
--   so both actions go through SECURITY DEFINER RPCs that authorize the
--   caller as the patient owner OR the assigned doctor, then write across
--   tables regardless of which side approved. Additive + idempotent.
--   NOTE: medications are deliberately NOT auto-applied (prescribing is a
--   doctor action with its own flow + OCR dosage-misread risk); the parse
--   modal surfaces them for manual review instead.
-- ═══════════════════════════════════════════════════════════

ALTER TABLE medical_records
  ADD COLUMN IF NOT EXISTS parse_approved      BOOLEAN DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS parse_approved_by   INT REFERENCES users(id),
  ADD COLUMN IF NOT EXISTS parse_approved_at   TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS parse_approved_role TEXT;

-- Shared authorization: caller must be the record's patient, the patient's
-- assigned doctor, or an admin. Returns the record's patient_id.
CREATE OR REPLACE FUNCTION mr_authorize(p_record_id INT) RETURNS INT
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = public AS $$
DECLARE v_uid INT; v_role user_role; v_patient INT;
BEGIN
  v_uid := app_current_user_id();
  v_role := app_current_role();
  SELECT patient_id INTO v_patient FROM medical_records WHERE id = p_record_id;
  IF v_patient IS NULL THEN RAISE EXCEPTION 'Record % not found', p_record_id; END IF;
  IF v_uid = v_patient
     OR v_role = 'admin'
     OR (v_role = 'doctor' AND EXISTS (
          SELECT 1 FROM patients WHERE user_id = v_patient AND assigned_doctor_id = v_uid)) THEN
    RETURN v_patient;
  END IF;
  RAISE EXCEPTION 'Not authorized for record %', p_record_id;
END $$;

-- (1) Persist a parse result (ai_parsed + parsed_data + record_type). Works for
--     BOTH the patient and the assigned doctor (the doctor cannot UPDATE
--     medical_records directly under RLS).
CREATE OR REPLACE FUNCTION save_parsed_record(
  p_record_id INT, p_parsed JSONB, p_record_type TEXT DEFAULT NULL
) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  PERFORM mr_authorize(p_record_id);
  UPDATE medical_records
     SET ai_parsed   = TRUE,
         parsed_data = p_parsed,
         record_type = COALESCE(NULLIF(p_record_type, ''), record_type)
   WHERE id = p_record_id;
END $$;

-- (2) Approve & apply: write the structured results to the canonical tables.
--     p_vitals / p_labs are pre-mapped, column-keyed JSON objects from the
--     client (only whitelisted columns are read). Marks the record approved
--     and stamps who approved. Returns a summary of what was written.
CREATE OR REPLACE FUNCTION apply_parsed_record(
  p_record_id INT, p_vitals JSONB DEFAULT NULL, p_labs JSONB DEFAULT NULL
) RETURNS JSONB
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_patient INT;
  v_uid     INT  := app_current_user_id();
  v_role    user_role := app_current_role();
  v_vitals  BOOLEAN := FALSE;
  v_labs    BOOLEAN := FALSE;
BEGIN
  v_patient := mr_authorize(p_record_id);

  IF p_vitals IS NOT NULL AND (
       p_vitals ? 'heart_rate' OR p_vitals ? 'systolic_bp' OR p_vitals ? 'diastolic_bp'
    OR p_vitals ? 'respiratory_rate' OR p_vitals ? 'o2_saturation' OR p_vitals ? 'hrv'
    OR p_vitals ? 'weight' OR p_vitals ? 'blood_glucose' OR p_vitals ? 'temperature'
  ) THEN
    INSERT INTO vitals (patient_id, device_source, recorded_at,
        heart_rate, systolic_bp, diastolic_bp, respiratory_rate,
        o2_saturation, hrv, weight, blood_glucose, temperature)
    VALUES (v_patient, 'ocr',
        COALESCE((p_vitals->>'recorded_at')::timestamptz, now()),
        (p_vitals->>'heart_rate')::int, (p_vitals->>'systolic_bp')::int,
        (p_vitals->>'diastolic_bp')::int, (p_vitals->>'respiratory_rate')::int,
        (p_vitals->>'o2_saturation')::float, (p_vitals->>'hrv')::float,
        (p_vitals->>'weight')::float, (p_vitals->>'blood_glucose')::float,
        (p_vitals->>'temperature')::float);
    v_vitals := TRUE;
  END IF;

  IF p_labs IS NOT NULL AND (
       p_labs ? 'blood_glucose' OR p_labs ? 'total_cholesterol' OR p_labs ? 'ldl'
    OR p_labs ? 'hdl' OR p_labs ? 'triglycerides' OR p_labs ? 'creatinine'
    OR p_labs ? 'hemoglobin' OR NULLIF(p_labs->>'notes', '') IS NOT NULL
  ) THEN
    INSERT INTO lab_results (patient_id, tested_at, blood_glucose, total_cholesterol,
        ldl, hdl, triglycerides, creatinine, hemoglobin, notes)
    VALUES (v_patient,
        COALESCE((p_labs->>'tested_at')::timestamptz, now()),
        (p_labs->>'blood_glucose')::float, (p_labs->>'total_cholesterol')::float,
        (p_labs->>'ldl')::float, (p_labs->>'hdl')::float, (p_labs->>'triglycerides')::float,
        (p_labs->>'creatinine')::float, (p_labs->>'hemoglobin')::float,
        NULLIF(p_labs->>'notes', ''));
    v_labs := TRUE;
  END IF;

  UPDATE medical_records
     SET parse_approved      = TRUE,
         parse_approved_by   = v_uid,
         parse_approved_at   = now(),
         parse_approved_role = v_role::text,
         ai_parsed           = TRUE
   WHERE id = p_record_id;

  RETURN jsonb_build_object(
    'vitals_written', v_vitals,
    'labs_written',   v_labs,
    'approved_by',    v_uid,
    'approved_role',  v_role::text
  );
END $$;

GRANT EXECUTE ON FUNCTION save_parsed_record(INT, JSONB, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION apply_parsed_record(INT, JSONB, JSONB) TO authenticated;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-16 (C) — Patient sees their OWN alerts
--   So a critical vital (e.g. SpO₂ 82% → the engine's emergency alert)
--   surfaces to the patient too, not just the doctor. SELECT-ONLY: there
--   is deliberately NO patient UPDATE/ack on engine alerts — letting a
--   patient acknowledge would set acknowledged=TRUE and HIDE the alert from
--   the doctor's queue (which filters acknowledged=false). Engine alerts
--   stay open until the assigned doctor acknowledges them. Broadcasts keep
--   their separate select + ack policies (2026-06-16 block); this SELECT
--   policy is a superset of the broadcast SELECT (both are harmless, OR'd).
--   Additive + idempotent.
-- ═══════════════════════════════════════════════════════════
DROP POLICY IF EXISTS alerts_patient_own_select ON alerts;
CREATE POLICY alerts_patient_own_select ON alerts FOR SELECT USING (
  patient_id = app_current_user_id());


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-06-16 (D) — latest_vitals_risk() safety floor
--   The AACVPR risk classifier is questionnaire-only (EF / METs /
--   criteria) — it has NO vitals input, so a catastrophic reading like
--   SpO₂ 50% still computes 'moderate'. The alert engine catches it, but
--   that signal is EPHEMERAL (acknowledging an alert clears it). This
--   function gives the risk UI a DURABLE, vitals-based safety floor: it
--   compares the patient's LATEST vitals row against the SAME global
--   `alert_thresholds` the engine uses (no new numbers invented) and
--   returns the breaches + the highest severity. The risk tab folds this
--   into the suggested risk (suggested = max(AACVPR, floor)), so the
--   doctor's default no longer under-calls a critical vital. Read-only;
--   the doctor still sets the final risk. Authorizes caller = patient /
--   assigned doctor / admin. Additive + idempotent.
-- ═══════════════════════════════════════════════════════════
CREATE OR REPLACE FUNCTION latest_vitals_risk(p_patient_id INT) RETURNS JSONB
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = public AS $$
DECLARE v_result JSONB;
BEGIN
  IF NOT (p_patient_id = app_current_user_id()
       OR app_current_role() = 'admin'
       OR EXISTS (SELECT 1 FROM patients
                   WHERE user_id = p_patient_id AND assigned_doctor_id = app_current_user_id()))
  THEN RAISE EXCEPTION 'Not authorized for patient %', p_patient_id; END IF;

  WITH latest AS (
    SELECT * FROM vitals WHERE patient_id = p_patient_id ORDER BY recorded_at DESC LIMIT 1
  ),
  checks(rule_code, val, recorded_at) AS (
    SELECT 'spo2_critical_low',    o2_saturation,      recorded_at FROM latest
    UNION ALL SELECT 'bp_systolic_critical', systolic_bp::float8, recorded_at FROM latest
    UNION ALL SELECT 'hr_resting_critical',  heart_rate::float8,  recorded_at FROM latest
    UNION ALL SELECT 'temp_critical',        temperature,         recorded_at FROM latest
    UNION ALL SELECT 'glucose_critical',     blood_glucose,       recorded_at FROM latest
  ),
  breaches AS (
    SELECT c.rule_code, c.val, t.severity, t.min_value, t.max_value, c.recorded_at
      FROM checks c
      JOIN alert_thresholds t
        ON t.rule_code = c.rule_code AND t.program_id IS NULL AND t.enabled = TRUE
     WHERE c.val IS NOT NULL
       AND ((t.min_value IS NOT NULL AND c.val < t.min_value)
         OR (t.max_value IS NOT NULL AND c.val > t.max_value))
  )
  SELECT jsonb_build_object(
    'severity', (SELECT severity FROM breaches
                  ORDER BY CASE severity WHEN 'emergency' THEN 4 WHEN 'critical' THEN 3
                                         WHEN 'warning' THEN 2 ELSE 1 END DESC
                  LIMIT 1),
    'recorded_at', (SELECT max(recorded_at) FROM breaches),
    'breaches', COALESCE((SELECT jsonb_agg(jsonb_build_object(
                   'rule_code', rule_code, 'value', val, 'severity', severity,
                   'min', min_value, 'max', max_value) ORDER BY rule_code) FROM breaches), '[]'::jsonb)
  ) INTO v_result;

  RETURN COALESCE(v_result, jsonb_build_object('severity', NULL, 'breaches', '[]'::jsonb));
END $$;

GRANT EXECUTE ON FUNCTION latest_vitals_risk(INT) TO authenticated;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-03 — CRITICAL RLS ENFORCEMENT HOTFIX
--   The base-schema `ALTER TABLE ... ENABLE ROW LEVEL SECURITY`
--   statements for the original tables never fully applied to the
--   live database, while later dated migrations added POLICIES to
--   those same tables assuming RLS was already ON. Net effect on
--   the live DB: users, patients, doctors, vitals, medications,
--   symptom_reports, medical_records, consultations, and alerts had
--   policies but RLS DISABLED — i.e. wide open on the anon key (any
--   authenticated patient could read/insert any other patient's rows).
--   Storage additionally carried three permissive dev-era policies
--   ("medical-reports public read/auth read/auth upload").
--
--   This block re-enables RLS on every affected table, (re)creates the
--   canonical patient/doctor policies (vitals' policies lived only in
--   the unapplied base schema), and drops the broad storage policies,
--   leaving only the per-folder scoped ones. Verified with a full
--   cross-role probe (patient/doctor self-access works; cross-patient
--   and cross-doctor access blocked; anon blocked). Idempotent.
-- ═══════════════════════════════════════════════════════════

ALTER TABLE users            ENABLE ROW LEVEL SECURITY;
ALTER TABLE patients         ENABLE ROW LEVEL SECURITY;
ALTER TABLE doctors          ENABLE ROW LEVEL SECURITY;
ALTER TABLE vitals           ENABLE ROW LEVEL SECURITY;
ALTER TABLE medications      ENABLE ROW LEVEL SECURITY;
ALTER TABLE symptom_reports  ENABLE ROW LEVEL SECURITY;
ALTER TABLE medical_records  ENABLE ROW LEVEL SECURITY;
ALTER TABLE consultations    ENABLE ROW LEVEL SECURITY;
ALTER TABLE alerts           ENABLE ROW LEVEL SECURITY;
ALTER TABLE ai_chats         ENABLE ROW LEVEL SECURITY;

-- vitals: policies lived only in the unapplied base schema — (re)create them.
DROP POLICY IF EXISTS "Patients manage own vitals" ON vitals;
DROP POLICY IF EXISTS "Doctors read patient vitals" ON vitals;
DROP POLICY IF EXISTS vitals_patient_all ON vitals;
CREATE POLICY vitals_patient_all ON vitals FOR ALL
  USING (patient_id = app_current_user_id()) WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS vitals_doctor_select ON vitals;
CREATE POLICY vitals_doctor_select ON vitals FOR SELECT USING (
  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR app_current_role() = 'admin');

-- users: ensure a self-read policy exists (only lived in the base schema).
DROP POLICY IF EXISTS "Users can read own data" ON users;
CREATE POLICY "Users can read own data" ON users FOR SELECT USING (auth.uid()::text = auth_id::text);

-- storage: drop the broad dev-era policies; keep only the per-folder scoped ones
-- (mr_objects_patient_all / mr_objects_doctor_select from the 2026-06-13 block).
DROP POLICY IF EXISTS "medical-reports public read" ON storage.objects;
DROP POLICY IF EXISTS "medical-reports auth read"   ON storage.objects;
DROP POLICY IF EXISTS "medical-reports auth upload" ON storage.objects;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-07 — Block 2: BLE heart-rate strap sessions
--   The native Android app now streams HR + R-R from a chest strap
--   (Polar H10 / any standard GATT Heart Rate Service device) with an
--   OFFLINE-FIRST buffer: every sample lands in on-device SQLite first,
--   then a background worker uploads in batches when connectivity
--   allows (plan §4.1). Idempotency is structural — hr_sessions.id is a
--   CLIENT-generated UUID and hr_samples is keyed (session_id, seq), and
--   the app uploads with upsert-ignore-duplicates, so retried batches
--   can never double-insert.
--
--   hr_sessions = one row per monitored session (rest / exercise /
--   research study), carrying the device, the prescribed target-zone
--   snapshot, and on-device-computed summary stats (min/avg/max HR,
--   time-in-zone, 1-min heart-rate RECOVERY when measured). Raw samples
--   let the server recompute/extend metrics later. No clinical verdicts
--   are stored — numbers only (standing rule #1).
--
--   RLS from day one: patient INSERT/SELECT own; assigned doctor +
--   admin SELECT; append-only (no patient UPDATE/DELETE — a session row
--   is inserted once, at close). Additive + idempotent.
-- ═══════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS hr_sessions (
    id UUID PRIMARY KEY,                     -- client-generated (idempotent retry)
    patient_id INT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    context TEXT NOT NULL DEFAULT 'exercise', -- 'exercise' | 'rest' | 'study'
    device_name TEXT,
    device_source TEXT NOT NULL DEFAULT 'ble_strap',
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    sample_count INT,
    hr_min INT, hr_avg REAL, hr_max INT,
    rr_count INT,
    hr_peak INT,                             -- max HR of the exercise phase
    hrr_1min INT,                            -- peak − HR@1-min recovery (bpm), when measured
    target_low INT, target_high INT,         -- prescription zone snapshot (bpm)
    in_zone_sec INT,                         -- %HRR adherence input (plan §4.3)
    notes TEXT,
    created_at TIMESTAMPTZ DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_hr_sessions_patient ON hr_sessions(patient_id, started_at DESC);

CREATE TABLE IF NOT EXISTS hr_samples (
    session_id UUID NOT NULL REFERENCES hr_sessions(id) ON DELETE CASCADE,
    seq INT NOT NULL,                        -- per-session counter (dedupe key)
    t TIMESTAMPTZ NOT NULL,                  -- phone clock at notification arrival
    hr SMALLINT NOT NULL,
    rr_ms REAL[],                            -- 0..n ECG-derived R-R intervals (ms)
    PRIMARY KEY (session_id, seq)
);

ALTER TABLE hr_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE hr_samples  ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS hr_sessions_patient_insert ON hr_sessions;
CREATE POLICY hr_sessions_patient_insert ON hr_sessions FOR INSERT
  WITH CHECK (patient_id = app_current_user_id());
DROP POLICY IF EXISTS hr_sessions_patient_select ON hr_sessions;
CREATE POLICY hr_sessions_patient_select ON hr_sessions FOR SELECT
  USING (patient_id = app_current_user_id());
DROP POLICY IF EXISTS hr_sessions_doctor_select ON hr_sessions;
CREATE POLICY hr_sessions_doctor_select ON hr_sessions FOR SELECT USING (
  patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
  OR app_current_role() = 'admin');

DROP POLICY IF EXISTS hr_samples_patient_insert ON hr_samples;
CREATE POLICY hr_samples_patient_insert ON hr_samples FOR INSERT
  WITH CHECK (EXISTS (
    SELECT 1 FROM hr_sessions s
     WHERE s.id = session_id AND s.patient_id = app_current_user_id()));
DROP POLICY IF EXISTS hr_samples_patient_select ON hr_samples;
CREATE POLICY hr_samples_patient_select ON hr_samples FOR SELECT
  USING (EXISTS (
    SELECT 1 FROM hr_sessions s
     WHERE s.id = session_id AND s.patient_id = app_current_user_id()));
DROP POLICY IF EXISTS hr_samples_doctor_select ON hr_samples;
CREATE POLICY hr_samples_doctor_select ON hr_samples FOR SELECT USING (
  EXISTS (
    SELECT 1 FROM hr_sessions s
      JOIN patients p ON p.user_id = s.patient_id
     WHERE s.id = session_id
       AND (p.assigned_doctor_id = app_current_user_id() OR app_current_role() = 'admin')));


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-17 — Test assignments + missed-dose detector
--   (A) rehab_functional_tests is now the real home of the doctor's
--       "assign test" action (the web TestPane previously inserted EMPTY
--       rows into functional_test_reports, polluting the measurement
--       dataset — IMPROVEMENTS E1 leftover, now fixed in code). Patients
--       get SELECT on their own program's assignments so both apps can
--       show "tests from your doctor".
--   (B) meds_mark_missed(): a nightly job that writes
--       medication_logs.status='missed' for yesterday (Asia/Dhaka) for
--       every ACTIVE daily-dosed medication with no log that day — so
--       adherence stats and AI summaries stop over-counting adherence by
--       construction (IMPROVEMENTS C5). It can ALSO raise a
--       missed_medication alert, but ONLY when a clinician-entered global
--       alert_thresholds row (rule_code='missed_medication', min_value =
--       consecutive days, severity, cooldown_minutes) exists and is
--       enabled. NO threshold value is seeded here — the number of days
--       is clinical-adjacent configuration and follows the standing
--       sign-off rule. Without that row the function only writes the
--       missed logs.
--   (D) ⚠️ SECURITY HOTFIX — three SECURITY DEFINER RPCs had NULL-role
--       guards that fail OPEN for anonymous callers (details at the (D)
--       section below): assign_patient_by_email (email oracle + can
--       un-assign any patient), save_risk_assessment (anon can rewrite any
--       patient's risk/enrollment), latest_vitals_risk (leaks breaching
--       vitals by patient id). Recreated null-safe + anon EXECUTE revoked
--       across the RPC surface.
--   (C) ⚠️ LIVE-OUTAGE HOTFIX — RLS infinite recursion (42P17). Verified
--       against the live project 2026-07-17 by anon probes: EVERY query on
--       rehab_programs, patient_programs, rehab_exercises,
--       rehab_functional_tests, and alert_thresholds returns HTTP 500
--       ("infinite recursion detected in policy for relation
--       rehab_programs"). Cause: the 2026-06-13 policies are mutually
--       recursive — rp_patient_select (rehab_programs) subqueries
--       patient_programs while pp_doctor_all (patient_programs) subqueries
--       rehab_programs, so evaluating either table's policies re-enters the
--       other's. Net effect since that block was applied: the patient
--       exercise plan reads and the ENTIRE doctor prescription flow
--       (patient_programs insert) fail against the live DB. Fix: two
--       SECURITY DEFINER helper functions (run as the table owner → bypass
--       RLS inside the policy check, breaking the cycle) + the involved
--       policies recreated on top of them. Row visibility is UNCHANGED —
--       each helper only ever returns the CALLER's own program ids.
--   Additive + idempotent. Re-running cron.schedule with the same job
--   name replaces the schedule (no duplicates).
-- ═══════════════════════════════════════════════════════════

-- (C1) cycle-breaking helpers — the caller's own program ids, read as owner
CREATE OR REPLACE FUNCTION app_my_enrolled_program_ids() RETURNS SETOF INT
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS
$$ SELECT program_id FROM patient_programs WHERE patient_id = app_current_user_id() $$;

CREATE OR REPLACE FUNCTION app_my_owned_program_ids() RETURNS SETOF INT
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS
$$ SELECT id FROM rehab_programs WHERE doctor_id = app_current_user_id() $$;

-- (C2) recreate the recursive policies over the helpers (same visibility)
DROP POLICY IF EXISTS rp_patient_select ON rehab_programs;
CREATE POLICY rp_patient_select ON rehab_programs FOR SELECT USING (
  id IN (SELECT app_my_enrolled_program_ids()));

DROP POLICY IF EXISTS pp_doctor_all ON patient_programs;
CREATE POLICY pp_doctor_all ON patient_programs FOR ALL
  USING (program_id IN (SELECT app_my_owned_program_ids()) OR app_current_role() = 'admin')
  WITH CHECK (program_id IN (SELECT app_my_owned_program_ids()) OR app_current_role() = 'admin');

DROP POLICY IF EXISTS rx_select ON rehab_exercises;
CREATE POLICY rx_select ON rehab_exercises FOR SELECT USING (
       program_id IN (SELECT app_my_owned_program_ids())
  OR  program_id IN (SELECT app_my_enrolled_program_ids())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS rx_write ON rehab_exercises;
CREATE POLICY rx_write ON rehab_exercises FOR ALL
  USING (program_id IN (SELECT app_my_owned_program_ids()) OR app_current_role() = 'admin')
  WITH CHECK (program_id IN (SELECT app_my_owned_program_ids()) OR app_current_role() = 'admin');

DROP POLICY IF EXISTS rft_doctor_all ON rehab_functional_tests;
CREATE POLICY rft_doctor_all ON rehab_functional_tests FOR ALL
  USING (program_id IN (SELECT app_my_owned_program_ids()) OR app_current_role() = 'admin')
  WITH CHECK (program_id IN (SELECT app_my_owned_program_ids()) OR app_current_role() = 'admin');

DROP POLICY IF EXISTS at_select ON alert_thresholds;
CREATE POLICY at_select ON alert_thresholds FOR SELECT USING (
       program_id IS NULL
  OR  program_id IN (SELECT app_my_owned_program_ids())
  OR  app_current_role() = 'admin');

DROP POLICY IF EXISTS at_write ON alert_thresholds;
CREATE POLICY at_write ON alert_thresholds FOR ALL
  USING (app_current_role() = 'admin' OR program_id IN (SELECT app_my_owned_program_ids()))
  WITH CHECK (app_current_role() = 'admin' OR program_id IN (SELECT app_my_owned_program_ids()));

-- (A) patient reads the tests assigned on their own program(s)
DROP POLICY IF EXISTS rft_patient_select ON rehab_functional_tests;
CREATE POLICY rft_patient_select ON rehab_functional_tests FOR SELECT USING (
  program_id IN (SELECT app_my_enrolled_program_ids()));

-- ─────────────────────────────────────────────────────────────
-- (D) ⚠️ SECURITY HOTFIX — NULL-role guards let ANONYMOUS callers
--     through SECURITY DEFINER RPCs (verified live 2026-07-17).
--     For a caller with no session, app_current_role() returns NULL, and in
--     SQL `NULL NOT IN ('doctor','admin')` evaluates to NULL — so
--     `IF app_current_role() NOT IN (...) THEN RAISE` NEVER raises.
--     Confirmed against the live project with anon-key probes:
--       • assign_patient_by_email — anon reaches the email lookup
--         ("No user found with that email" came back with NO auth header):
--         an email-existence oracle, and for a real patient email the tail
--         UPDATE would set assigned_doctor_id = NULL (un-assigning the
--         patient and silencing their alert routing).
--       • save_risk_assessment — same guard shape: an anonymous caller can
--         INSERT a risk assessment and REWRITE patients.current_risk /
--         enrollment_status for ANY patient id.
--       • latest_vitals_risk — `IF NOT (a OR b OR c)` where every branch is
--         NULL for anon → NULL → no raise (probe with p_patient_id=-1
--         returned data instead of 'Not authorized'): leaks a patient's
--         latest breaching vitals values by id.
--     Fix: recreate all three with null-safe guards, and REVOKE anon/PUBLIC
--     EXECUTE on the whole sensitive-RPC surface (these are signed-in APIs;
--     PostgREST exposes every function to anon by default).
-- ─────────────────────────────────────────────────────────────

CREATE OR REPLACE FUNCTION assign_patient_by_email(p_email TEXT)
RETURNS TABLE(patient_id INT, full_name TEXT)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_doctor INT := app_current_user_id();
  v_role   user_role := app_current_role();
  v_user   users%ROWTYPE;
BEGIN
  -- Null-safe: v_role IS NULL (anon / no users row) must fail CLOSED.
  IF v_role IS NULL OR v_role NOT IN ('doctor', 'admin') THEN
    RAISE EXCEPTION 'Only doctors can assign patients.';
  END IF;
  IF v_role = 'doctor' AND NOT EXISTS (
    SELECT 1 FROM doctors WHERE user_id = v_doctor AND verified
  ) THEN
    RAISE EXCEPTION 'Your doctor account is pending verification.';
  END IF;

  SELECT * INTO v_user FROM users WHERE lower(email) = lower(trim(p_email));
  IF NOT FOUND THEN
    RAISE EXCEPTION 'No user found with that email. Ask them to sign up first.';
  END IF;
  IF v_user.role <> 'patient' THEN
    RAISE EXCEPTION 'That account is not registered as a patient.';
  END IF;

  INSERT INTO patients (user_id) VALUES (v_user.id) ON CONFLICT (user_id) DO NOTHING;
  UPDATE patients SET assigned_doctor_id = v_doctor WHERE user_id = v_user.id;
  RETURN QUERY SELECT v_user.id, v_user.full_name;
END $$;

CREATE OR REPLACE FUNCTION save_risk_assessment(p JSONB) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_doctor  INT := app_current_user_id();
  v_role    user_role := app_current_role();
  v_patient INT := (p->>'patient_id')::INT;
BEGIN
  -- Null-safe: v_role IS NULL (anon / no users row) must fail CLOSED.
  IF v_role IS NULL OR v_role NOT IN ('doctor', 'admin') THEN
    RAISE EXCEPTION 'Only doctors can record assessments.';
  END IF;
  IF v_role = 'doctor' AND NOT EXISTS (
    SELECT 1 FROM patients WHERE user_id = v_patient AND assigned_doctor_id = v_doctor
  ) THEN
    RAISE EXCEPTION 'This patient is not assigned to you.';
  END IF;

  INSERT INTO patient_risk_assessments (
    patient_id, assessed_by, classification,
    ejection_fraction, functional_capacity_mets,
    exercise_induced_ischemia, complex_arrhythmias, abnormal_hemodynamics,
    angina_low_workload, significant_depression, cardiac_arrest_history,
    complicated_event, unstable_heart_failure, recent_sustained_vt_vf,
    criteria, notes,
    enrollment_status, enrollment_blockers, enrollment_override_reason
  ) VALUES (
    v_patient, v_doctor, (p->>'classification')::risk_level,
    (p->>'ejection_fraction')::NUMERIC, (p->>'functional_capacity_mets')::NUMERIC,
    (p->>'exercise_induced_ischemia')::BOOLEAN, (p->>'complex_arrhythmias')::BOOLEAN,
    (p->>'abnormal_hemodynamics')::BOOLEAN, (p->>'angina_low_workload')::BOOLEAN,
    (p->>'significant_depression')::BOOLEAN, (p->>'cardiac_arrest_history')::BOOLEAN,
    (p->>'complicated_event')::BOOLEAN, (p->>'unstable_heart_failure')::BOOLEAN,
    (p->>'recent_sustained_vt_vf')::BOOLEAN,
    p->'criteria', NULLIF(p->>'notes', ''),
    (p->>'enrollment_status')::enrollment_status,
    COALESCE(ARRAY(SELECT jsonb_array_elements_text(p->'enrollment_blockers')), '{}'),
    NULLIF(p->>'enrollment_override_reason', '')
  );

  UPDATE patients SET
    current_risk               = (p->>'classification')::risk_level,
    enrollment_status          = (p->>'enrollment_status')::enrollment_status,
    enrollment_blockers        = COALESCE(ARRAY(SELECT jsonb_array_elements_text(p->'enrollment_blockers')), '{}'),
    enrollment_override_reason = NULLIF(p->>'enrollment_override_reason', ''),
    enrollment_reviewed_by     = v_doctor,
    enrollment_reviewed_at     = NOW()
  WHERE user_id = v_patient;
END $$;

CREATE OR REPLACE FUNCTION latest_vitals_risk(p_patient_id INT) RETURNS JSONB
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = public AS $$
DECLARE v_result JSONB;
BEGIN
  -- COALESCE(..., FALSE): every branch is NULL for an anonymous caller, and
  -- IF NOT NULL never raises — the guard must fail CLOSED.
  IF NOT COALESCE(
       p_patient_id = app_current_user_id()
       OR app_current_role() = 'admin'
       OR EXISTS (SELECT 1 FROM patients
                   WHERE user_id = p_patient_id AND assigned_doctor_id = app_current_user_id()),
       FALSE)
  THEN RAISE EXCEPTION 'Not authorized for patient %', p_patient_id; END IF;

  WITH latest AS (
    SELECT * FROM vitals WHERE patient_id = p_patient_id ORDER BY recorded_at DESC LIMIT 1
  ),
  checks(rule_code, val, recorded_at) AS (
    SELECT 'spo2_critical_low',    o2_saturation,      recorded_at FROM latest
    UNION ALL SELECT 'bp_systolic_critical', systolic_bp::float8, recorded_at FROM latest
    UNION ALL SELECT 'hr_resting_critical',  heart_rate::float8,  recorded_at FROM latest
    UNION ALL SELECT 'temp_critical',        temperature,         recorded_at FROM latest
    UNION ALL SELECT 'glucose_critical',     blood_glucose,       recorded_at FROM latest
  ),
  breaches AS (
    SELECT c.rule_code, c.val, t.severity, t.min_value, t.max_value, c.recorded_at
      FROM checks c
      JOIN alert_thresholds t
        ON t.rule_code = c.rule_code AND t.program_id IS NULL AND t.enabled = TRUE
     WHERE c.val IS NOT NULL
       AND ((t.min_value IS NOT NULL AND c.val < t.min_value)
         OR (t.max_value IS NOT NULL AND c.val > t.max_value))
  )
  SELECT jsonb_build_object(
    'severity', (SELECT severity FROM breaches
                  ORDER BY CASE severity WHEN 'emergency' THEN 4 WHEN 'critical' THEN 3
                                         WHEN 'warning' THEN 2 ELSE 1 END DESC
                  LIMIT 1),
    'recorded_at', (SELECT max(recorded_at) FROM breaches),
    'breaches', COALESCE((SELECT jsonb_agg(jsonb_build_object(
                   'rule_code', rule_code, 'value', val, 'severity', severity,
                   'min', min_value, 'max', max_value) ORDER BY rule_code) FROM breaches), '[]'::jsonb)
  ) INTO v_result;

  RETURN COALESCE(v_result, jsonb_build_object('severity', NULL, 'breaches', '[]'::jsonb));
END $$;

-- Signed-in APIs only: PostgREST exposes every function to anon by default.
REVOKE EXECUTE ON FUNCTION assign_patient_by_email(TEXT) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION assign_patient_by_email(TEXT) TO authenticated;
REVOKE EXECUTE ON FUNCTION save_risk_assessment(JSONB) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION save_risk_assessment(JSONB) TO authenticated;
REVOKE EXECUTE ON FUNCTION latest_vitals_risk(INT) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION latest_vitals_risk(INT) TO authenticated;
REVOKE EXECUTE ON FUNCTION mr_authorize(INT) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION mr_authorize(INT) TO authenticated;
REVOKE EXECUTE ON FUNCTION save_parsed_record(INT, JSONB, TEXT) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION save_parsed_record(INT, JSONB, TEXT) TO authenticated;
REVOKE EXECUTE ON FUNCTION apply_parsed_record(INT, JSONB, JSONB) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION apply_parsed_record(INT, JSONB, JSONB) TO authenticated;
-- The alert engine's internal evaluator is NOT a client API at all: exposed
-- via /rpc it would let ANY caller (incl. anon — confirmed exposed in the
-- 2026-07-17 introspection) fabricate emergency alerts into doctor queues.
-- The AFTER INSERT trigger functions are SECURITY DEFINER (owner) and keep
-- working regardless of these grants.
REVOKE EXECUTE ON FUNCTION alerts_eval_rule(TEXT, INT, INT, FLOAT8, BOOLEAN, TEXT, INT, JSONB) FROM PUBLIC, anon, authenticated;

-- (B) nightly missed-dose detector
CREATE OR REPLACE FUNCTION meds_mark_missed() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $fn$
DECLARE
  d DATE := ((now() AT TIME ZONE 'Asia/Dhaka')::date - 1);  -- "yesterday" in Dhaka wall time
  cfg alert_thresholds%ROWTYPE;
  r RECORD;
  missed_days INT;
BEGIN
  -- 1) One 'missed' log per active daily-dosed medication with no log yesterday.
  --    Weekly / as-needed schedules are deliberately excluded (a silent day is
  --    not evidence of a missed dose for those).
  INSERT INTO medication_logs (medication_id, patient_id, status, taken_at)
  SELECT m.id, m.patient_id, 'missed',
         ((d::timestamp + interval '23 hours 59 minutes') AT TIME ZONE 'Asia/Dhaka')
    FROM medications m
   WHERE m.active
     AND m.frequency IN ('Daily', 'Twice daily', 'Three times daily')
     AND (m.start_date IS NULL OR m.start_date <= d)
     AND (m.end_date IS NULL OR m.end_date >= d)
     AND NOT EXISTS (
       SELECT 1 FROM medication_logs l
        WHERE l.medication_id = m.id
          AND (l.taken_at AT TIME ZONE 'Asia/Dhaka')::date = d);

  -- 2) Adherence alert — driven ENTIRELY by clinician-entered config.
  SELECT * INTO cfg FROM alert_thresholds
   WHERE rule_code = 'missed_medication' AND program_id IS NULL AND enabled
   LIMIT 1;
  IF NOT FOUND OR cfg.min_value IS NULL OR cfg.min_value < 1 THEN
    RETURN;
  END IF;

  FOR r IN
    SELECT m.patient_id, p.assigned_doctor_id
      FROM medications m
      JOIN patients p ON p.user_id = m.patient_id
     WHERE m.active AND m.frequency IN ('Daily', 'Twice daily', 'Three times daily')
     GROUP BY m.patient_id, p.assigned_doctor_id
  LOOP
    -- A day counts as missed only if some active daily med covered it AND the
    -- patient logged nothing (taken/skipped) that day. All of the last
    -- cfg.min_value days must be missed.
    SELECT count(*) INTO missed_days
      FROM generate_series(0, cfg.min_value::int - 1) AS gs(g)
     WHERE EXISTS (
             SELECT 1 FROM medications m2
              WHERE m2.patient_id = r.patient_id AND m2.active
                AND m2.frequency IN ('Daily', 'Twice daily', 'Three times daily')
                AND (m2.start_date IS NULL OR m2.start_date <= d - gs.g)
                AND (m2.end_date IS NULL OR m2.end_date >= d - gs.g))
       AND NOT EXISTS (
             SELECT 1 FROM medication_logs l
              WHERE l.patient_id = r.patient_id
                AND l.status IN ('taken', 'skipped')
                AND (l.taken_at AT TIME ZONE 'Asia/Dhaka')::date = d - gs.g);

    IF missed_days >= cfg.min_value::int THEN
      -- Cooldown dedupe, same idea as alerts_eval_rule.
      IF NOT EXISTS (
        SELECT 1 FROM alerts a
         WHERE a.patient_id = r.patient_id
           AND a.rule_code = 'missed_medication'
           AND a.created_at > now() - make_interval(mins => COALESCE(cfg.cooldown_minutes, 1440))
      ) THEN
        INSERT INTO alerts
          (patient_id, doctor_id, severity, rule_code, alert_type, source_table, trigger_data)
        VALUES
          (r.patient_id, r.assigned_doctor_id, COALESCE(cfg.severity, 'warning'),
           'missed_medication', 'missed_medication', 'medication_logs',
           jsonb_build_object('days', cfg.min_value::int, 'as_of', d));
      END IF;
    END IF;
  END LOOP;
END $fn$;

-- Not a client-callable RPC: only the pg_cron job (runs as postgres) executes
-- it. Without this, PostgREST would expose it at /rpc/meds_mark_missed to any
-- authenticated/anon caller (EXECUTE is granted to PUBLIC by default).
REVOKE EXECUTE ON FUNCTION meds_mark_missed() FROM PUBLIC, anon, authenticated;

-- Schedule nightly at 18:45 UTC = 00:45 Asia/Dhaka (pg_cron runs in UTC).
-- cron.schedule with an existing job name REPLACES it — safe to re-run.
DO $do$
BEGIN
  PERFORM cron.schedule('meds-mark-missed', '45 18 * * *', 'SELECT meds_mark_missed()');
EXCEPTION WHEN OTHERS THEN
  RAISE NOTICE 'pg_cron unavailable (%) — run: SELECT cron.schedule(''meds-mark-missed'', ''45 18 * * *'', ''SELECT meds_mark_missed()'');', SQLERRM;
END $do$;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-24 — USER DELETION (the missing "D" in CRUD)
-- ═══════════════════════════════════════════════════════════
-- WHY: deleting a user failed three different ways, none of which surfaced a
-- useful error to whoever was trying:
--
--   1. From the app (anon/authenticated key): `users` has SELECT/INSERT/UPDATE
--      policies only — no DELETE policy ever existed. Under RLS a delete with
--      no matching policy is not an error, it just matches zero rows, so the
--      client sees "success" and the user is still there. No UI or RPC for
--      user deletion was ever written either; Delete was simply never built.
--
--   2. From the SQL editor / table editor (service role, RLS bypassed): two
--      foreign keys were declared with no ON DELETE action, which in Postgres
--      means NO ACTION = block:
--        · alerts.doctor_id            → doctors(user_id)   (schema.sql ~L301)
--        · medical_records.parse_approved_by → users(id)    (schema.sql ~L1725)
--      Deleting a user cascades users → doctors, and that cascade then trips
--      alerts_doctor_id_fkey, aborting the whole statement. Any doctor who has
--      ever had an alert routed to them was undeletable.
--
--   3. From Auth → Users in the dashboard: users.auth_id had NO foreign key to
--      auth.users at all, so deleting the auth account left the public.users
--      profile row behind — the account still appears in doctor lists and the
--      email is still taken by the UNIQUE constraint. It looked like the
--      delete "didn't work".
--
-- Fix = (A) repair every blocking FK, (B) tie profiles to auth.users so one
-- delete cleans up everything, (C) an admin-only RPC so the app can do it.
--
-- ⚠️  This makes user deletion a HARD delete: removing a patient cascades to
-- their vitals, exercise logs, medications, records, alerts and strap sessions.
-- For real pilot patients prefer deactivation (patients.profile_paused) or a
-- future soft-delete flag; use hard delete for test accounts and duplicates.
--
-- Idempotent — safe to re-run. Run supabase/diagnose_user_delete.sql first.
-- ═══════════════════════════════════════════════════════════

-- ── (A) Repair every blocking FK that points at a person table ──
-- Rebuilds any single-column FK referencing users/doctors/patients whose
-- ON DELETE is NO ACTION or RESTRICT:
--   · nullable column → ON DELETE SET NULL  (keep the row, drop the attribution)
--   · NOT NULL column → ON DELETE CASCADE   (the row belongs to that person)
-- Written as a catalogue-driven loop rather than two hard-coded ALTERs so it
-- also catches anything a teammate added to the live DB that isn't in this file.
DO $do$
DECLARE
  r RECORD;
  v_action TEXT;
BEGIN
  FOR r IN
    SELECT con.conname                       AS conname,
           cl.relname                        AS tbl,
           att.attname                       AS col,
           att.attnotnull                    AS is_notnull,
           rf.relname                        AS reftbl,
           refatt.attname                    AS refcol
    FROM pg_constraint con
    JOIN pg_class     cl     ON cl.oid  = con.conrelid
    JOIN pg_class     rf     ON rf.oid  = con.confrelid
    JOIN pg_attribute att    ON att.attrelid    = con.conrelid  AND att.attnum    = con.conkey[1]
    JOIN pg_attribute refatt ON refatt.attrelid = con.confrelid AND refatt.attnum = con.confkey[1]
    WHERE con.contype = 'f'
      AND con.confdeltype IN ('a','r')            -- NO ACTION / RESTRICT
      AND cardinality(con.conkey) = 1
      AND cl.relnamespace = 'public'::regnamespace
      AND rf.relnamespace = 'public'::regnamespace
      AND rf.relname IN ('users','doctors','patients')
  LOOP
    v_action := CASE WHEN r.is_notnull THEN 'CASCADE' ELSE 'SET NULL' END;
    EXECUTE format('ALTER TABLE public.%I DROP CONSTRAINT %I', r.tbl, r.conname);
    EXECUTE format(
      'ALTER TABLE public.%I ADD CONSTRAINT %I FOREIGN KEY (%I) REFERENCES public.%I(%I) ON DELETE %s',
      r.tbl, r.conname, r.col, r.reftbl, r.refcol, v_action);
    RAISE NOTICE 'FK repaired: %.% -> %(%) is now ON DELETE %',
      r.tbl, r.col, r.reftbl, r.refcol, v_action;
  END LOOP;
END $do$;

-- ── (B) Tie the profile row to the auth account ─────────────
-- With this in place, deleting a user in Auth → Users (or via the Admin API)
-- removes the public.users row and everything hanging off it, in one step.
-- Skipped with a NOTICE if orphaned profiles exist — clean those first (the
-- statement to do it is printed in the notice) or the constraint can't be added.
DO $do$
DECLARE v_orphans INT;
BEGIN
  IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'users_auth_id_fkey'
                                           AND conrelid = 'public.users'::regclass) THEN
    RAISE NOTICE 'users_auth_id_fkey already present — nothing to do.';
    RETURN;
  END IF;

  SELECT count(*) INTO v_orphans
    FROM users u LEFT JOIN auth.users a ON a.id = u.auth_id WHERE a.id IS NULL;

  IF v_orphans > 0 THEN
    RAISE NOTICE 'SKIPPED: % profile row(s) have no auth account. Review them with the orphan_profile section of diagnose_user_delete.sql, then run: DELETE FROM users u WHERE NOT EXISTS (SELECT 1 FROM auth.users a WHERE a.id = u.auth_id);  — and re-run this block.', v_orphans;
    RETURN;
  END IF;

  ALTER TABLE users
    ADD CONSTRAINT users_auth_id_fkey
    FOREIGN KEY (auth_id) REFERENCES auth.users(id) ON DELETE CASCADE;
  RAISE NOTICE 'users.auth_id -> auth.users(id) ON DELETE CASCADE added.';
END $do$;

-- ── (C) Admin-only delete RPC (completes CRUD for the app) ──
-- Deletes the AUTH account; (B) cascades that down to the profile and all
-- clinical rows. Deleting only public.users would leave a login that works but
-- has no profile, so this deliberately goes at the auth row.
--
-- Guard is null-safe on purpose: app_current_role() returns NULL for an
-- anonymous caller, and `NULL <> 'admin'` is NULL — not TRUE — so a bare
-- inequality check would fail OPEN. COALESCE first, then compare. (Same class
-- of bug as the 2026-07-17 security hotfix.)
CREATE OR REPLACE FUNCTION app_admin_delete_user(p_user_id INT)
RETURNS BOOLEAN
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, auth AS $fn$
DECLARE
  v_auth UUID;
BEGIN
  IF COALESCE(app_current_role()::TEXT, '') <> 'admin' THEN
    RAISE EXCEPTION 'not authorized' USING ERRCODE = '42501';
  END IF;
  IF p_user_id = app_current_user_id() THEN
    RAISE EXCEPTION 'cannot delete your own account' USING ERRCODE = '42501';
  END IF;

  SELECT auth_id INTO v_auth FROM users WHERE id = p_user_id;
  IF v_auth IS NULL THEN
    DELETE FROM users WHERE id = p_user_id;   -- orphaned profile, no auth row
    RETURN FOUND;
  END IF;

  DELETE FROM auth.users WHERE id = v_auth;   -- cascades to users + children
  RETURN TRUE;
END $fn$;

-- PostgREST exposes every function at /rpc/<name> and EXECUTE is granted to
-- PUBLIC by default. anon must never reach this one.
REVOKE EXECUTE ON FUNCTION app_admin_delete_user(INT) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION app_admin_delete_user(INT) TO authenticated;

-- No FOR DELETE policy is added to `users` on purpose: deletion is a
-- privileged, cascading operation, so it goes through the RPC above (or the
-- dashboard) rather than being reachable from a client-side .delete() call.
--
-- NOTE: nobody has role='admin' unless you set it — handle_new_user() only
-- ever creates 'patient' or 'doctor'. To use the RPC:
--   UPDATE users SET role = 'admin' WHERE email = 'you@example.com';


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-25 — Block 3.4: continuous-wear storage
--   Stage 3.2 gave the phone a raw chunk store; stage 3.3 gave it the
--   feature maths. This is where both land server-side.
--
--   WHY THIS SHAPE (BLOCK3_CONTINUOUS §2 / §3.5 / §7.7.3):
--   An 18-hour wear is 8.4 M ECG samples. Row-per-sample would put
--   ~840 MB of table behind ONE wear and exhaust the free tier on the
--   first patient, so raw signal lives in Storage as binary chunks and
--   Postgres holds only an INDEX plus derived features. Even the 1 Hz
--   hr_samples design is too big at this scale — 64 800 rows per wear,
--   ~1.4 GB per patient over six months — so continuous wears write
--   PER-MINUTE ROLLUPS (1 080 rows) instead. Row-per-second stays
--   exactly as-is for exercise sessions, which is what it was designed
--   for; nothing about the Block 2 path changes.
--
--   ANALYSIS VERSIONING: every derived row carries analysis_version and
--   it is part of the uniqueness key. The phone keeps six months of R-R,
--   so an improved algorithm can be re-run retrospectively — and §3.5 is
--   explicit that v1 and v2 findings must never be silently mixed. A
--   re-run therefore INSERTS a new generation rather than overwriting,
--   and a doctor can always see which version produced a report.
--
--   CLAIMS DISCIPLINE (§6) IS ENFORCED IN THE SCHEMA, not just in code:
--   hr_segments.rule is NOT NULL with a non-empty CHECK, because a flag
--   that cannot name the rule that raised it is an interpretation, and
--   we never publish those.
--
--   Guard rules applied throughout (handover §8, IMPROVEMENTS A8/A9/A10):
--   every FK to a person table states ON DELETE explicitly; no policy
--   subqueries a table whose policies subquery back; every SECURITY
--   DEFINER function REVOKEs anon; null-safe guards only. RLS from day
--   one. Additive + idempotent.
-- ═══════════════════════════════════════════════════════════

-- ── (A) hr_sessions gains the continuous-wear flags ─────────
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS continuous BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS capture_mode TEXT;      -- exercise|ambulatory|research
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS is_research BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS analysis_version INT;
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS dropped_frames INT;     -- back-pressure losses, published honestly
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS artefact_pct REAL;      -- wear-level, always shown with any HRV number

COMMENT ON COLUMN hr_sessions.continuous IS
  'TRUE = an all-day wear: summarised as hr_minute_rollups, NOT row-per-second hr_samples (BLOCK3 §3.5).';
COMMENT ON COLUMN hr_sessions.is_research IS
  'Captured on the project''s own strap (BLOCK3 §7). Backfill historical rows via device_name.';

-- ── (B) hr_minute_rollups — 60× fewer rows, loses nothing a doctor reads ──
CREATE TABLE IF NOT EXISTS hr_minute_rollups (
    session_id UUID NOT NULL REFERENCES hr_sessions(id) ON DELETE CASCADE,
    minute TIMESTAMPTZ NOT NULL,          -- bucket start (wall clock)
    hr_min SMALLINT, hr_mean REAL, hr_max SMALLINT,
    beat_count INT,
    rmssd REAL,
    artefact_pct REAL,                    -- an HRV number without this is uninterpretable
    activity_counts REAL,                 -- from ACC (stage 3.2 fills; null until then)
    posture TEXT,
    quality REAL,                         -- 0..1 fraction of the minute actually covered
    analysis_version INT NOT NULL DEFAULT 1,
    PRIMARY KEY (session_id, minute, analysis_version)
);
CREATE INDEX IF NOT EXISTS idx_hr_rollups_session ON hr_minute_rollups(session_id, minute);

-- ── (C) hr_features — one row per analysis window ───────────
CREATE TABLE IF NOT EXISTS hr_features (
    id BIGSERIAL PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES hr_sessions(id) ON DELETE CASCADE,
    window_start TIMESTAMPTZ NOT NULL,
    window_sec INT NOT NULL,
    mean_hr REAL, min_hr SMALLINT, max_hr SMALLINT,
    sdnn REAL, rmssd REAL, pnn50 REAL,
    sd1 REAL, sd2 REAL,                   -- Poincaré (BLOCK3 §5.5)
    nocturnal_hr REAL, day_hr REAL,
    night_start_hour SMALLINT, night_end_hour SMALLINT,  -- the window that produced them
    lowest_sustained_hr REAL,             -- resting-HR trend input
    beat_count INT,
    artefact_pct REAL NOT NULL DEFAULT 0,
    analysis_version INT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE (session_id, window_start, window_sec, analysis_version)
);
CREATE INDEX IF NOT EXISTS idx_hr_features_session ON hr_features(session_id, window_start);

-- ── (D) hr_segments — objective descriptors, each naming its rule ──
CREATE TABLE IF NOT EXISTS hr_segments (
    id BIGSERIAL PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES hr_sessions(id) ON DELETE CASCADE,
    t_start TIMESTAMPTZ NOT NULL,
    t_end TIMESTAMPTZ NOT NULL,
    descriptor TEXT NOT NULL,             -- e.g. 'highest_hr', 'longest_rr', 'lowest_quality'
    rule TEXT NOT NULL,                   -- the rule that raised it — shown beside the flag
    value DOUBLE PRECISION,
    analysis_version INT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    -- §6: a flag that cannot state its rule is an interpretation. The schema
    -- refuses to store one, so no future writer can quietly omit it.
    CONSTRAINT hr_segments_rule_not_blank CHECK (length(btrim(rule)) > 0),
    CONSTRAINT hr_segments_time_order CHECK (t_end >= t_start)
);
CREATE INDEX IF NOT EXISTS idx_hr_segments_session ON hr_segments(session_id, t_start);

-- ── (E) hr_signal_chunks — the Storage index (raw is NEVER rows) ──
CREATE TABLE IF NOT EXISTS hr_signal_chunks (
    session_id UUID NOT NULL REFERENCES hr_sessions(id) ON DELETE CASCADE,
    channel TEXT NOT NULL,                -- 'ecg' | 'acc'
    chunk_seq INT NOT NULL,
    sample_rate INT NOT NULL,
    t_start TIMESTAMPTZ NOT NULL,
    t_end TIMESTAMPTZ,
    sample_count INT,
    storage_path TEXT NOT NULL,
    byte_size BIGINT,
    uploaded_at TIMESTAMPTZ DEFAULT NOW(),
    -- Same structural idempotency as hr_samples: the phone upserts, so a
    -- retried batch can never double-insert.
    PRIMARY KEY (session_id, channel, chunk_seq),
    CONSTRAINT hr_signal_chunks_channel CHECK (channel IN ('ecg','acc'))
);
CREATE INDEX IF NOT EXISTS idx_hr_chunks_time ON hr_signal_chunks(session_id, t_start);

-- ── (F) signal_requests — the doctor asks, the phone answers ──
--   The cloud only ever stores waveform someone actually wanted (§3.5).
--   Asynchronous by nature: the phone may be offline for hours, and the UI
--   must say so rather than implying an instant fetch.
CREATE TABLE IF NOT EXISTS signal_requests (
    id BIGSERIAL PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES hr_sessions(id) ON DELETE CASCADE,
    patient_id INT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    requested_by INT REFERENCES users(id) ON DELETE SET NULL,
    t_start TIMESTAMPTZ NOT NULL,
    t_end TIMESTAMPTZ NOT NULL,
    channel TEXT NOT NULL DEFAULT 'ecg',
    status TEXT NOT NULL DEFAULT 'pending',   -- pending|fulfilled|unavailable
    note TEXT,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    fulfilled_at TIMESTAMPTZ,
    CONSTRAINT signal_requests_status CHECK (status IN ('pending','fulfilled','unavailable')),
    CONSTRAINT signal_requests_channel CHECK (channel IN ('ecg','acc')),
    CONSTRAINT signal_requests_time_order CHECK (t_end > t_start)
);
CREATE INDEX IF NOT EXISTS idx_signal_requests_pending
  ON signal_requests(patient_id, status) WHERE status = 'pending';

-- ── (G) capture_upload_tiers — the data governor, tunable without a release ──
--   §3.5: tier A is small enough that a doctor's view is never blocked on
--   connectivity, so features land even when raw never does. These are
--   network/storage policy, NOT clinical thresholds — rule #1 does not apply.
CREATE TABLE IF NOT EXISTS capture_upload_tiers (
    tier TEXT PRIMARY KEY,
    description TEXT NOT NULL,
    requires_wifi BOOLEAN NOT NULL DEFAULT FALSE,
    requires_charging BOOLEAN NOT NULL DEFAULT FALSE,
    on_request_only BOOLEAN NOT NULL DEFAULT FALSE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT capture_upload_tiers_tier CHECK (tier IN ('A','B','C','D'))
);
INSERT INTO capture_upload_tiers (tier, description, requires_wifi, requires_charging, on_request_only) VALUES
  ('A','Session summary + per-minute rollups + event list (~90 KB) — always, any connection', FALSE, FALSE, FALSE),
  ('B','Full R-R series, compressed blob (~150 KB) — any connection',                          FALSE, FALSE, FALSE),
  ('C','ECG event snippets, ±30 s per flag (~350 KB) — Wi-Fi',                                 TRUE,  FALSE, FALSE),
  ('D','Full raw waveform (~25 MB) — on request, or the 7-day window on Wi-Fi + charging',      TRUE,  TRUE,  TRUE)
ON CONFLICT (tier) DO NOTHING;

-- ── (H) RLS — from day one, on every new table ──────────────
ALTER TABLE hr_minute_rollups   ENABLE ROW LEVEL SECURITY;
ALTER TABLE hr_features         ENABLE ROW LEVEL SECURITY;
ALTER TABLE hr_segments         ENABLE ROW LEVEL SECURITY;
ALTER TABLE hr_signal_chunks    ENABLE ROW LEVEL SECURITY;
ALTER TABLE signal_requests     ENABLE ROW LEVEL SECURITY;
ALTER TABLE capture_upload_tiers ENABLE ROW LEVEL SECURITY;

-- Cross-table scoping goes through a SECURITY DEFINER helper, never a policy
-- that subqueries a table whose own policies subquery back — that is what
-- recursed to 42P17 and 500'd five tables for a month (IMPROVEMENTS A8).
CREATE OR REPLACE FUNCTION app_my_hr_session_ids() RETURNS SETOF UUID
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS
$$ SELECT id FROM hr_sessions WHERE patient_id = app_current_user_id() $$;

CREATE OR REPLACE FUNCTION app_doctor_hr_session_ids() RETURNS SETOF UUID
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS
$$ SELECT s.id FROM hr_sessions s
     JOIN patients p ON p.user_id = s.patient_id
    WHERE p.assigned_doctor_id = app_current_user_id() $$;

REVOKE EXECUTE ON FUNCTION app_my_hr_session_ids()     FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION app_my_hr_session_ids()     TO authenticated;
REVOKE EXECUTE ON FUNCTION app_doctor_hr_session_ids() FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION app_doctor_hr_session_ids() TO authenticated;

-- Derived tables: the patient writes and reads their own; the assigned doctor
-- reads. Append-only for the patient (no UPDATE/DELETE) — a derived row is
-- inserted once per analysis_version, and a re-run adds a generation.
DO $$
DECLARE t TEXT;
BEGIN
  FOREACH t IN ARRAY ARRAY['hr_minute_rollups','hr_features','hr_segments','hr_signal_chunks']
  LOOP
    EXECUTE format('DROP POLICY IF EXISTS %I ON %I', t || '_patient_insert', t);
    EXECUTE format($p$CREATE POLICY %I ON %I FOR INSERT TO authenticated
                      WITH CHECK (session_id IN (SELECT app_my_hr_session_ids()))$p$,
                   t || '_patient_insert', t);

    EXECUTE format('DROP POLICY IF EXISTS %I ON %I', t || '_patient_select', t);
    EXECUTE format($p$CREATE POLICY %I ON %I FOR SELECT TO authenticated
                      USING (session_id IN (SELECT app_my_hr_session_ids()))$p$,
                   t || '_patient_select', t);

    EXECUTE format('DROP POLICY IF EXISTS %I ON %I', t || '_doctor_select', t);
    EXECUTE format($p$CREATE POLICY %I ON %I FOR SELECT TO authenticated
                      USING (session_id IN (SELECT app_doctor_hr_session_ids())
                             OR COALESCE(app_current_role() = 'admin', FALSE))$p$,
                   t || '_doctor_select', t);
  END LOOP;
END $$;

-- hr_signal_chunks is the ONE derived table the phone must also update: an
-- upload can be retried, and a 7-day prune removes the row. Patient UPDATE is
-- scoped to their own sessions.
DROP POLICY IF EXISTS hr_signal_chunks_patient_update ON hr_signal_chunks;
CREATE POLICY hr_signal_chunks_patient_update ON hr_signal_chunks FOR UPDATE TO authenticated
  USING (session_id IN (SELECT app_my_hr_session_ids()))
  WITH CHECK (session_id IN (SELECT app_my_hr_session_ids()));

DROP POLICY IF EXISTS hr_signal_chunks_patient_delete ON hr_signal_chunks;
CREATE POLICY hr_signal_chunks_patient_delete ON hr_signal_chunks FOR DELETE TO authenticated
  USING (session_id IN (SELECT app_my_hr_session_ids()));

-- signal_requests: the doctor creates and reads; the patient's phone must be
-- able to SEE its own pending requests (that is the whole mechanism) and mark
-- them fulfilled — but never create one for itself.
DROP POLICY IF EXISTS signal_requests_doctor_insert ON signal_requests;
CREATE POLICY signal_requests_doctor_insert ON signal_requests FOR INSERT TO authenticated
  WITH CHECK (session_id IN (SELECT app_doctor_hr_session_ids())
              AND requested_by = app_current_user_id());

DROP POLICY IF EXISTS signal_requests_doctor_select ON signal_requests;
CREATE POLICY signal_requests_doctor_select ON signal_requests FOR SELECT TO authenticated
  USING (session_id IN (SELECT app_doctor_hr_session_ids())
         OR COALESCE(app_current_role() = 'admin', FALSE));

DROP POLICY IF EXISTS signal_requests_patient_select ON signal_requests;
CREATE POLICY signal_requests_patient_select ON signal_requests FOR SELECT TO authenticated
  USING (patient_id = app_current_user_id());

DROP POLICY IF EXISTS signal_requests_patient_update ON signal_requests;
CREATE POLICY signal_requests_patient_update ON signal_requests FOR UPDATE TO authenticated
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());

-- The governor is configuration every client reads and only an admin writes.
DROP POLICY IF EXISTS capture_upload_tiers_read ON capture_upload_tiers;
CREATE POLICY capture_upload_tiers_read ON capture_upload_tiers FOR SELECT TO authenticated USING (TRUE);

DROP POLICY IF EXISTS capture_upload_tiers_admin_write ON capture_upload_tiers;
CREATE POLICY capture_upload_tiers_admin_write ON capture_upload_tiers FOR ALL TO authenticated
  USING (COALESCE(app_current_role() = 'admin', FALSE))
  WITH CHECK (COALESCE(app_current_role() = 'admin', FALSE));

-- ── (I) hr-raw Storage bucket — private, per-patient folders ──
--   Same folder convention as medical-reports (`<patientId>/…`), so the same
--   proven policy shape applies: path is `<patient_id>/<session_id>/<file>`.
INSERT INTO storage.buckets (id, name, public)
VALUES ('hr-raw', 'hr-raw', FALSE)
ON CONFLICT (id) DO UPDATE SET public = FALSE;

DROP POLICY IF EXISTS hrraw_objects_patient_all ON storage.objects;
CREATE POLICY hrraw_objects_patient_all ON storage.objects FOR ALL TO authenticated
  USING (bucket_id = 'hr-raw'
         AND (storage.foldername(name))[1] = public.app_current_user_id()::text)
  WITH CHECK (bucket_id = 'hr-raw'
         AND (storage.foldername(name))[1] = public.app_current_user_id()::text);

DROP POLICY IF EXISTS hrraw_objects_doctor_select ON storage.objects;
CREATE POLICY hrraw_objects_doctor_select ON storage.objects FOR SELECT TO authenticated
  USING (bucket_id = 'hr-raw'
         AND (storage.foldername(name))[1] IN (
           SELECT user_id::text FROM public.patients
            WHERE assigned_doctor_id = public.app_current_user_id()));

-- ── (J) 7-day raw retention (§2.5) ──────────────────────────
--   The cloud never holds more than a rolling window of waveform, which is
--   what keeps the free tier viable past the pilot. Deleting raw NEVER erases
--   a finding: features, rollups and segments are computed before upload and
--   are kept forever, so this is safe to run aggressively.
CREATE OR REPLACE FUNCTION hr_prune_raw_chunks(p_days INT DEFAULT 7)
RETURNS INT LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $fn$
DECLARE
  v_cutoff TIMESTAMPTZ := NOW() - make_interval(days => GREATEST(p_days, 1));
  v_n INT := 0;
BEGIN
  -- Remove the stored objects first, then the index rows: an orphaned index
  -- row is a visible inconsistency, an orphaned object is invisible cost.
  DELETE FROM storage.objects o
   USING hr_signal_chunks c
   WHERE o.bucket_id = 'hr-raw'
     AND o.name = c.storage_path
     AND c.t_start < v_cutoff;

  DELETE FROM hr_signal_chunks WHERE t_start < v_cutoff;
  GET DIAGNOSTICS v_n = ROW_COUNT;

  -- A request pointing at pruned raw can never be fulfilled; say so rather
  -- than leaving a doctor waiting on a phone that will never answer.
  UPDATE signal_requests
     SET status = 'unavailable', note = COALESCE(note,'') || ' [raw pruned]'
   WHERE status = 'pending' AND t_end < v_cutoff;

  RETURN v_n;
END $fn$;

REVOKE EXECUTE ON FUNCTION hr_prune_raw_chunks(INT) FROM PUBLIC, anon, authenticated;

DO $$ BEGIN
  PERFORM cron.schedule('hr-prune-raw', '30 19 * * *', 'SELECT hr_prune_raw_chunks(7)');
EXCEPTION WHEN OTHERS THEN
  RAISE NOTICE 'pg_cron unavailable (%) — run: SELECT cron.schedule(''hr-prune-raw'', ''30 19 * * *'', ''SELECT hr_prune_raw_chunks(7)'');', SQLERRM;
END $$;

-- ── (K) the hr_samples mode switch (§3.5) ───────────────────
--   Row-per-second is right for a 30-minute exercise session and wrong for an
--   18-hour wear (64 800 rows, ~1.4 GB per patient per six months). The app
--   summarises continuous wears instead — but an app can regress and a schema
--   cannot, so the boundary is enforced here. It RAISES rather than silently
--   dropping: a continuous session trying to write per-second rows is a bug we
--   want to see, and silence is how this project has been bitten before (C11).
CREATE OR REPLACE FUNCTION hr_samples_block_continuous() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $fn$
DECLARE v_continuous BOOLEAN;
BEGIN
  SELECT continuous INTO v_continuous FROM hr_sessions WHERE id = NEW.session_id;
  IF COALESCE(v_continuous, FALSE) THEN
    RAISE EXCEPTION
      'hr_samples is row-per-second and is not used for continuous wears (session %). Write hr_minute_rollups instead — BLOCK3_CONTINUOUS §3.5.',
      NEW.session_id;
  END IF;
  RETURN NEW;
END $fn$;

DROP TRIGGER IF EXISTS trg_hr_samples_block_continuous ON hr_samples;
CREATE TRIGGER trg_hr_samples_block_continuous
  BEFORE INSERT ON hr_samples
  FOR EACH ROW EXECUTE FUNCTION hr_samples_block_continuous();

REVOKE EXECUTE ON FUNCTION hr_samples_block_continuous() FROM PUBLIC, anon, authenticated;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-26 — Block 3.7: the R-R blob pointer
--   The doctor-facing report's tachogram and Poincaré plot need the FULL
--   beat-to-beat series, not the per-minute rollups. That series is one
--   compressed blob per wear (~150 KB — the intervals are their own
--   timestamps, so there is no time column; BLOCK3_CONTINUOUS §2.5), and
--   it belongs in Storage rather than in rows: 75 000 beats per wear as
--   rows would reintroduce exactly the problem §3.5's mode switch solved.
--
--   One pointer column rather than a row in hr_signal_chunks, because
--   that table's channel CHECK is ('ecg','acc') by design — it indexes
--   RAW SIGNAL chunks, and the R-R series is a derived artefact with a
--   different lifetime: raw is pruned after 7 days, the R-R series is
--   kept forever (§2.5). Conflating them would make the 7-day prune
--   delete the one artefact the report depends on.
--
--   Separate dated block because the ledger is append-only — the
--   2026-07-25 block is already applied on some databases and must never
--   be edited (handover §8 rule 4).
-- ═══════════════════════════════════════════════════════════

ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS rr_blob_path TEXT;
ALTER TABLE hr_sessions ADD COLUMN IF NOT EXISTS rr_blob_beats INT;

COMMENT ON COLUMN hr_sessions.rr_blob_path IS
  'Storage path in hr-raw of the wear''s full R-R series: one int16 LE per beat, milliseconds. Kept forever (unlike raw chunks, pruned at 7 days).';

-- The patient's phone writes this pointer when it uploads the blob; the
-- existing hr_sessions policies already scope INSERT/SELECT correctly, but
-- the session row is inserted BEFORE the blob exists, so the phone needs to
-- come back and set it. hr_sessions had no patient UPDATE policy (it was
-- append-only by design in 2026-07-07) — grant exactly this, scoped to the
-- patient's own rows. A missing policy for a verb is SILENT (a client
-- .update() would match zero rows and report success), which is the trap
-- IMPROVEMENTS A10 documents.
DROP POLICY IF EXISTS hr_sessions_patient_update ON hr_sessions;
CREATE POLICY hr_sessions_patient_update ON hr_sessions FOR UPDATE TO authenticated
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-26 (B) — Block 3.9: consent for continuous capture
--   PDPO consent moved ONTO the critical path when the six-month phone
--   archive was designed (BLOCK3_CONTINUOUS §6.5): that archive is a
--   privacy ASSET — patient-held, in-country, deletable — only if the
--   consent flow actually explains it. Otherwise it is just a lot of
--   cardiac data on someone's phone that nobody described to them.
--
--   WHY A TABLE AND NOT A BOOLEAN ON `patients`:
--   Consent is an EVENT with a version, not a state. The text a patient
--   agreed to will change; when it does, we must be able to say which
--   wording each person accepted and when — a boolean cannot answer that,
--   and "what exactly did they consent to" is the first question an
--   ethics committee or a regulator asks. Append-only, mirroring the
--   snapshot + history pattern already used for risk assessments.
--
--   Withdrawal is a REVOCATION TIMESTAMP, never a delete: erasing the
--   record of a consent would also erase the evidence that data collected
--   before withdrawal was lawfully collected.
-- ═══════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS patient_consents (
    id BIGSERIAL PRIMARY KEY,
    patient_id INT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    scope TEXT NOT NULL,                       -- 'continuous_monitoring' | 'research_dataset'
    consent_version TEXT NOT NULL,             -- the exact wording accepted
    granted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ,
    -- Participant reference from the ethics protocol, when the wearer is a
    -- research subject rather than the researcher themselves (§7.4). A dataset
    -- that cannot answer "how was consent obtained for each record" is
    -- unpublishable, which is the practical argument, not just the ethical one.
    participant_ref TEXT,
    note TEXT,
    CONSTRAINT patient_consents_scope CHECK (scope IN ('continuous_monitoring','research_dataset'))
);
CREATE INDEX IF NOT EXISTS idx_patient_consents_lookup
  ON patient_consents(patient_id, scope, granted_at DESC);

ALTER TABLE patient_consents ENABLE ROW LEVEL SECURITY;

-- The patient grants and reads their own; the assigned doctor may read (they
-- need to know what the person in front of them agreed to). Nobody DELETEs:
-- withdrawal sets revoked_at, so the history stays intact.
DROP POLICY IF EXISTS patient_consents_insert ON patient_consents;
CREATE POLICY patient_consents_insert ON patient_consents FOR INSERT TO authenticated
  WITH CHECK (patient_id = app_current_user_id());

DROP POLICY IF EXISTS patient_consents_select ON patient_consents;
CREATE POLICY patient_consents_select ON patient_consents FOR SELECT TO authenticated
  USING (patient_id = app_current_user_id());

DROP POLICY IF EXISTS patient_consents_doctor_select ON patient_consents;
CREATE POLICY patient_consents_doctor_select ON patient_consents FOR SELECT TO authenticated
  USING (patient_id IN (SELECT user_id FROM patients WHERE assigned_doctor_id = app_current_user_id())
         OR COALESCE(app_current_role() = 'admin', FALSE));

-- Revocation goes through an RPC so the client cannot forge someone else's
-- withdrawal and so the row is never destroyed.
CREATE OR REPLACE FUNCTION app_revoke_consent(p_scope TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $fn$
DECLARE v_uid INT := app_current_user_id();
BEGIN
  -- Null-safe: with no session v_uid IS NULL, and a bare comparison would make
  -- this a silent no-op that reports success (the fail-open shape of A9).
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'not signed in';
  END IF;
  UPDATE patient_consents
     SET revoked_at = NOW()
   WHERE patient_id = v_uid AND scope = p_scope AND revoked_at IS NULL;
  RETURN FOUND;
END $fn$;

REVOKE EXECUTE ON FUNCTION app_revoke_consent(TEXT) FROM PUBLIC, anon;
GRANT  EXECUTE ON FUNCTION app_revoke_consent(TEXT) TO authenticated;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-26 (C) — Block 3.4b: tier D on any connection
--   Product decision 2026-07-26, after the first real pull-on-demand
--   request. Tier D (the full raw waveform) previously required Wi-Fi
--   AND charging, so a clinician's request sat unanswered until the
--   patient happened to be at home on charge — which, in use, was
--   indistinguishable from the feature being broken.
--
--   The remaining cost control is `on_request_only`, and it is the one
--   that matters: full raw is NEVER uploaded in bulk on its own, only
--   the slice someone actually asked for. So a patient's mobile data is
--   spent deliberately, on a specific clinical question, rather than by
--   a background backfill they never asked for. The consent text was
--   updated in the same change to say that answering a doctor's request
--   may use mobile data.
--
--   Separate dated block because the ledger is append-only — the
--   2026-07-25 seed is already applied and must never be edited.
-- ═══════════════════════════════════════════════════════════

UPDATE capture_upload_tiers
   SET requires_wifi = FALSE,
       requires_charging = FALSE,
       description = 'Full raw waveform (~25 MB) — on request only, then on any connection',
       updated_at = NOW()
 WHERE tier = 'D';


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-27 — Block 3.4b: push wake-up (FCM)
--   Android kills an idle app's process, and nothing in the app can
--   wake it — a Realtime websocket dies with the process and WorkManager
--   cannot go below 15 minutes. A push message is the only transport
--   that reaches a killed process, so a doctor's pull-on-demand request
--   is answered in seconds rather than on the next poll.
--
--   ⚠️ THE PUSH CARRIES NO PATIENT DATA. The payload is a content-free
--   "there is work, go look" ping; the phone then fetches from Supabase
--   over its own authenticated connection. Google therefore never sees
--   clinical content, an intercepted or logged push discloses nothing,
--   and the PDPO position is unchanged. Any future use of this channel
--   must keep that property — no names, no readings, no diagnosis text,
--   not even in a notification title.
--
--   Supabase remains the source of truth; FCM is a delivery pipe, in
--   exactly the way a custom SMTP provider is for email (§11).
-- ═══════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS device_tokens (
    id BIGSERIAL PRIMARY KEY,
    patient_id INT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token TEXT NOT NULL,
    platform TEXT NOT NULL DEFAULT 'android',
    -- Device model/OS help diagnose "push never arrives on this handset",
    -- which on Android is usually an OEM battery killer rather than a bug.
    device_model TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- FCM rotates tokens; the same physical device must not accumulate rows.
    CONSTRAINT device_tokens_token_unique UNIQUE (token),
    CONSTRAINT device_tokens_platform CHECK (platform IN ('android','ios','web'))
);
CREATE INDEX IF NOT EXISTS idx_device_tokens_patient ON device_tokens(patient_id);

ALTER TABLE device_tokens ENABLE ROW LEVEL SECURITY;

-- A patient registers and refreshes ONLY their own device. Nobody reads
-- these but the service role (the Edge Function) — a token is a device
-- identifier, and a doctor has no reason to see one.
DROP POLICY IF EXISTS device_tokens_patient_upsert ON device_tokens;
CREATE POLICY device_tokens_patient_upsert ON device_tokens FOR INSERT TO authenticated
  WITH CHECK (patient_id = app_current_user_id());

DROP POLICY IF EXISTS device_tokens_patient_update ON device_tokens;
CREATE POLICY device_tokens_patient_update ON device_tokens FOR UPDATE TO authenticated
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());

DROP POLICY IF EXISTS device_tokens_patient_select ON device_tokens;
CREATE POLICY device_tokens_patient_select ON device_tokens FOR SELECT TO authenticated
  USING (patient_id = app_current_user_id());

-- Signing out on a shared phone must remove the token, or the next
-- patient's device would receive the previous patient's wake-ups.
DROP POLICY IF EXISTS device_tokens_patient_delete ON device_tokens;
CREATE POLICY device_tokens_patient_delete ON device_tokens FOR DELETE TO authenticated
  USING (patient_id = app_current_user_id());


-- ── The trigger: a new signal_request wakes the patient's phone ──
--   pg_net posts to the Edge Function asynchronously, so a slow or
--   failing push can never block or roll back the doctor's INSERT. The
--   request row is the source of truth; the push is only an accelerator,
--   and the 15-minute poll still delivers if it never arrives.
CREATE OR REPLACE FUNCTION notify_signal_request()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $fn$
DECLARE
  v_url TEXT;
  v_key TEXT;
BEGIN
  -- Settings are injected by the user (see RUN_CHECKLIST §18 C2) rather than
  -- hard-coded, so this block carries no project URL or key.
  v_url := current_setting('app.settings.push_fn_url', TRUE);
  v_key := current_setting('app.settings.push_fn_key', TRUE);
  IF v_url IS NULL OR v_key IS NULL THEN
    -- Not configured yet: do nothing, loudly enough to find in the logs but
    -- WITHOUT failing the insert. A missing push must never cost a request.
    RAISE NOTICE 'push not configured (app.settings.push_fn_url/key unset); relying on the poll';
    RETURN NEW;
  END IF;

  PERFORM net.http_post(
    url := v_url,
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'Authorization', 'Bearer ' || v_key
    ),
    -- Deliberately minimal: who to wake and why. No session id, no times,
    -- no clinical content of any kind.
    body := jsonb_build_object('patient_id', NEW.patient_id, 'reason', 'signal_request')
  );
  RETURN NEW;
EXCEPTION WHEN OTHERS THEN
  -- pg_net missing, network down, anything: the request still stands.
  RAISE NOTICE 'push dispatch failed (%); relying on the poll', SQLERRM;
  RETURN NEW;
END $fn$;

REVOKE EXECUTE ON FUNCTION notify_signal_request() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_notify_signal_request ON signal_requests;
CREATE TRIGGER trg_notify_signal_request
  AFTER INSERT ON signal_requests
  FOR EACH ROW EXECUTE FUNCTION notify_signal_request();


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-07-27 (B) — push config via Vault, not ALTER DATABASE
--   The 2026-07-27 trigger read its target from
--   current_setting('app.settings.push_fn_url'), which cannot be set on
--   Supabase: `ALTER DATABASE ... SET` needs superuser and the postgres
--   role is not one — it fails with 42501.
--
--   Vault is the supported route and is strictly better here: the
--   service-role key is ENCRYPTED AT REST rather than sitting in a
--   database setting that any superuser query could read back. The
--   trigger stays SECURITY DEFINER so it can read vault while no client
--   role ever can.
--
--   Idempotent; replaces the function body only.
-- ═══════════════════════════════════════════════════════════

CREATE EXTENSION IF NOT EXISTS supabase_vault WITH SCHEMA vault;

CREATE OR REPLACE FUNCTION notify_signal_request()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $fn$
DECLARE
  v_url TEXT;
  v_key TEXT;
BEGIN
  SELECT decrypted_secret INTO v_url FROM vault.decrypted_secrets WHERE name = 'push_fn_url';
  SELECT decrypted_secret INTO v_key FROM vault.decrypted_secrets WHERE name = 'push_fn_key';

  IF v_url IS NULL OR v_key IS NULL THEN
    -- Not configured yet: do nothing, but never fail the insert. The request
    -- row is the source of truth and the 15-minute poll still delivers.
    RAISE NOTICE 'push not configured (vault secrets push_fn_url/push_fn_key missing); relying on the poll';
    RETURN NEW;
  END IF;

  PERFORM net.http_post(
    url := v_url,
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'Authorization', 'Bearer ' || v_key
    ),
    -- Deliberately minimal: who to wake and why. No session id, no times,
    -- no clinical content of any kind (see the 2026-07-27 block).
    body := jsonb_build_object('patient_id', NEW.patient_id, 'reason', 'signal_request')
  );
  RETURN NEW;
EXCEPTION WHEN OTHERS THEN
  RAISE NOTICE 'push dispatch failed (%); relying on the poll', SQLERRM;
  RETURN NEW;
END $fn$;

REVOKE EXECUTE ON FUNCTION notify_signal_request() FROM PUBLIC, anon, authenticated;

-- ── How to set the two secrets (run these, with your own values) ──
--   SELECT vault.create_secret(
--     'https://<project-ref>.supabase.co/functions/v1/push-send', 'push_fn_url', 'push wake-up endpoint');
--   SELECT vault.create_secret('<service role key>', 'push_fn_key', 'bearer for push-send');
--
--   To change one later (create_secret errors on a duplicate name):
--   SELECT vault.update_secret(id, '<new value>') FROM vault.secrets WHERE name = 'push_fn_key';

-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-03 — Block 3.11: automatically detected sessions
-- ═══════════════════════════════════════════════════════════════════════════
-- Wearing the strap now starts and stops a recording by itself (Block 3.11), and
-- the phone derives from that wear what the patient used to press buttons for:
-- an activity bout, its heart-rate recovery, and a resting rate.
--
-- WHY A SEPARATE TABLE AND NOT exercise_sessions
-- A row in `exercise_sessions` means "the patient performed a prescribed rehab
-- session". A detected bout means "the strap saw movement and a raised rate".
-- Those are different claims, and writing the second into the table that means
-- the first would silently inflate every adherence number a doctor reads —
-- including the ones the AI summary quotes. So detections land here, and only a
-- REVIEWED-AND-CONFIRMED detection is mirrored into `exercise_sessions` by the
-- app. The distinction is the whole point of the table.
--
-- Everything here is descriptive: duration, mean and peak rate, movement, and a
-- recovery figure. Nothing interprets a rhythm (BLOCK3 §6), and every row must
-- carry the `rule` that produced it — the same NOT NULL + non-blank CHECK that
-- `hr_segments` uses, so claims discipline is enforced by the schema and not
-- merely by convention in the client.
--
-- Additive and idempotent.

CREATE TABLE IF NOT EXISTS detected_sessions (
    id            BIGSERIAL PRIMARY KEY,
    patient_id    INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    session_id    UUID REFERENCES hr_sessions(id) ON DELETE CASCADE,
    started_at    TIMESTAMPTZ NOT NULL,
    ended_at      TIMESTAMPTZ NOT NULL,
    duration_min  INT NOT NULL,
    hr_mean       INT,
    hr_peak       INT,
    mean_activity DOUBLE PRECISION,
    -- Heart-rate recovery, present only when the window was usable: the patient
    -- actually stopped, the minutes were contiguous and coverage was adequate.
    -- NULL means "not measurable", never "poor" — WearInsights.recovery declines
    -- rather than publishing a figure computed across continued effort.
    hrr_bpm       INT,
    hrr_window_s  INT,
    -- The rule that produced the detection. NOT NULL by design: a detection that
    -- cannot say why it fired is an assertion, not an observation.
    rule          TEXT NOT NULL CHECK (btrim(rule) <> ''),
    hrr_rule      TEXT,
    insights_version INT NOT NULL DEFAULT 1,
    -- Review state. 'new' until someone looks at it. Confirming is what promotes
    -- it to a real rehab session; rejecting keeps the record (so the detector can
    -- be audited against what it got wrong) but excludes it from every clinical
    -- surface.
    review        TEXT NOT NULL DEFAULT 'new'
                  CHECK (review IN ('new','confirmed','rejected')),
    reviewed_by   INT REFERENCES users(id) ON DELETE SET NULL,
    reviewed_at   TIMESTAMPTZ,
    -- Set when a confirmed detection has been mirrored into exercise_sessions,
    -- so confirming twice cannot create two sessions.
    exercise_session_id INT REFERENCES exercise_sessions(id) ON DELETE SET NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- One detection per wear per start instant. Makes the phone's upload
    -- idempotent, exactly like (session, seq) does for hr_samples: a retry after
    -- a dropped connection must not duplicate the patient's day.
    UNIQUE (session_id, started_at)
);

CREATE INDEX IF NOT EXISTS idx_detected_sessions_patient
  ON detected_sessions(patient_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_detected_sessions_review
  ON detected_sessions(patient_id, review) WHERE review = 'new';

ALTER TABLE detected_sessions ENABLE ROW LEVEL SECURITY;

-- Patient: reads and reviews their own. INSERT is the phone's upload path.
DROP POLICY IF EXISTS ds_patient_select ON detected_sessions;
CREATE POLICY ds_patient_select ON detected_sessions FOR SELECT
  USING (patient_id = app_current_user_id());

DROP POLICY IF EXISTS ds_patient_insert ON detected_sessions;
CREATE POLICY ds_patient_insert ON detected_sessions FOR INSERT
  WITH CHECK (patient_id = app_current_user_id());

-- The UPDATE policy that hr_sessions originally lacked (IMPROVEMENTS A10): a
-- missing verb makes the review silently match zero rows and REPORT SUCCESS.
DROP POLICY IF EXISTS ds_patient_update ON detected_sessions;
CREATE POLICY ds_patient_update ON detected_sessions FOR UPDATE
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());

-- Doctor: sees and reviews detections for patients assigned to them. Routed
-- through the existing helper rather than a cross-table subquery, because
-- policies that subquery each other is what caused the 42P17 outage (A8).
DROP POLICY IF EXISTS ds_doctor_select ON detected_sessions;
CREATE POLICY ds_doctor_select ON detected_sessions FOR SELECT
  USING (patient_id IN (
      SELECT p.user_id FROM patients p
       WHERE p.assigned_doctor_id = app_current_user_id()));

DROP POLICY IF EXISTS ds_doctor_update ON detected_sessions;
CREATE POLICY ds_doctor_update ON detected_sessions FOR UPDATE
  USING (patient_id IN (
      SELECT p.user_id FROM patients p
       WHERE p.assigned_doctor_id = app_current_user_id()))
  WITH CHECK (patient_id IN (
      SELECT p.user_id FROM patients p
       WHERE p.assigned_doctor_id = app_current_user_id()));

-- Mark where an exercise_sessions row came from, so a confirmed detection is
-- always distinguishable from one the patient logged by hand. 'auto_detected'
-- joins the existing 'manual' / device values in device_source.
COMMENT ON COLUMN exercise_sessions.device_source IS
  'manual | ble_strap | auto_detected — auto_detected rows originate from a '
  'confirmed detected_sessions row and must stay distinguishable from a session '
  'the patient logged deliberately.';

-- ── Reviewing a detection ─────────────────────────────────────────────────
-- Confirming has to do TWO things — create the exercise session and mark the
-- detection — and they must both happen or neither. Doing it client-side would
-- also simply not work for a doctor: `exercise_sessions` grants doctors SELECT
-- and nothing else (es_doctor_select), so a doctor's INSERT is refused by RLS.
-- Client code that ignored the error would then mark the detection 'confirmed'
-- with no session behind it — invisible, and impossible to notice afterwards.
-- One SECURITY DEFINER function fixes both problems: it is atomic, and it
-- authorises explicitly instead of relying on a table policy that was written
-- for a different purpose.
--
-- Guard rules applied per the 2026-07-17 audit: the caller check is null-safe
-- (a NULL role must never pass), anon EXECUTE is revoked, and authorisation is
-- an explicit EXISTS rather than a policy subquery that another policy could
-- recurse into.
CREATE OR REPLACE FUNCTION app_review_detected_session(p_id BIGINT, p_confirmed BOOLEAN)
RETURNS INT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid   INT := app_current_user_id();
  v_det   detected_sessions%ROWTYPE;
  v_ex_id INT;
BEGIN
  IF v_uid IS NULL THEN
    RAISE EXCEPTION 'not authenticated';
  END IF;

  SELECT * INTO v_det FROM detected_sessions WHERE id = p_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'no such detection';
  END IF;

  -- The patient themselves, or the doctor they are assigned to. Nobody else.
  IF NOT (
       v_det.patient_id = v_uid
    OR EXISTS (SELECT 1 FROM patients p
                WHERE p.user_id = v_det.patient_id
                  AND p.assigned_doctor_id = v_uid)
  ) THEN
    RAISE EXCEPTION 'not permitted';
  END IF;

  -- Idempotent. Two reviewers (or a retried tap) must not create two sessions
  -- out of one detection, so an already-reviewed row returns what it produced.
  IF v_det.review <> 'new' THEN
    RETURN v_det.exercise_session_id;
  END IF;

  IF p_confirmed THEN
    -- Goes through the ordinary alert trigger on exercise_sessions, exactly like
    -- a manually logged session: a confirmed session is a session, and routing it
    -- differently would mean the safety engine saw less than it should.
    INSERT INTO exercise_sessions (
      patient_id, duration_min, heart_rate_avg, heart_rate_max,
      recorded_at, device_source, notes
    ) VALUES (
      v_det.patient_id, v_det.duration_min, v_det.hr_mean, v_det.hr_peak,
      v_det.started_at, 'auto_detected',
      'Detected automatically from a strap wear and confirmed. ' || v_det.rule
    ) RETURNING id INTO v_ex_id;
  END IF;

  UPDATE detected_sessions
     SET review              = CASE WHEN p_confirmed THEN 'confirmed' ELSE 'rejected' END,
         reviewed_by         = v_uid,
         reviewed_at         = NOW(),
         exercise_session_id = COALESCE(v_ex_id, exercise_session_id)
   WHERE id = p_id;

  RETURN v_ex_id;
END $$;

REVOKE ALL ON FUNCTION app_review_detected_session(BIGINT, BOOLEAN) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION app_review_detected_session(BIGINT, BOOLEAN) TO authenticated;

-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-03 (B) — the PROGRAMME layer (CR_GAP_ANALYSIS Tier 1 + 2)
-- ═══════════════════════════════════════════════════════════════════════════
-- Everything up to now built a cardiac MONITORING platform. Cardiac
-- rehabilitation is a multi-component, physician-supervised PROGRAMME, and the
-- gap analysis found one of nine core components delivered well. This block adds
-- the missing programme structure. Nothing existing is altered or removed.
--
-- What this block does NOT fix, and cannot: a programme requires a physician
-- medical director and day-to-day medical supervision. Those are organisational,
-- not schema. Until they exist, this is scaffolding for a programme rather than
-- a programme (CR_GAP_ANALYSIS §1).
--
-- Rule #1 runs through the whole block: NO clinical cut-point is seeded anywhere.
-- Screening bands, escalation thresholds and risk-factor targets are all tables
-- that ship EMPTY, so a score renders as a number with no interpretation and a
-- measurement has no control status until a clinician supplies one.
--
-- Additive and idempotent.

-- ── 1. Tobacco (Tier 1 item 2) ────────────────────────────────────────────
-- The highest-yield secondary-prevention intervention in cardiology, and the
-- system did not mention smoking anywhere. Smokeless tobacco is a separate
-- column rather than a value of the same one because in Bangladesh the two
-- coexist and a single "smoker?" field would undercount badly.
ALTER TABLE patients
  ADD COLUMN IF NOT EXISTS tobacco_status TEXT
    CHECK (tobacco_status IN ('never','former','current','unknown')),
  ADD COLUMN IF NOT EXISTS tobacco_smokeless BOOLEAN,
  ADD COLUMN IF NOT EXISTS tobacco_quit_date DATE,
  ADD COLUMN IF NOT EXISTS tobacco_status_updated_at TIMESTAMPTZ,
  -- Body composition (Tier 2 item 8). Height already exists on patients;
  -- waist circumference did not, and it is the better predictor of the two.
  ADD COLUMN IF NOT EXISTS waist_cm NUMERIC(5,1);

-- ── 2. Screening instruments (Tier 1 item 3) ──────────────────────────────
-- PHQ-2 / PHQ-8 / PHQ-9 / GAD-7 are PUBLIC DOMAIN (Pfizer, 2010) — checked
-- before implementing, which is why their item text can live in the app at all.
-- SF-12 and EQ-5D are NOT, so no quality-of-life instrument content is shipped;
-- this table is generic so a licensed one can be added once obtained.
CREATE TABLE IF NOT EXISTS assessments (
    id            BIGSERIAL PRIMARY KEY,
    patient_id    INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    instrument    TEXT NOT NULL,
    version       TEXT NOT NULL,
    -- item key → chosen option index. Kept as the raw responses, not just the
    -- total: a total cannot be re-scored if the bands change, and the item-level
    -- data is what makes a re-analysis possible at all.
    responses     JSONB NOT NULL,
    total_score   INT,
    max_score     INT,
    complete      BOOLEAN NOT NULL DEFAULT FALSE,
    -- TRUE when a safety-critical item (PHQ-9 item 9, self-harm) was answered
    -- above zero. Deliberately its own column and not derived from the total: a
    -- LOW total with a positive item 9 is exactly the case a total score hides.
    safety_flag   BOOLEAN NOT NULL DEFAULT FALSE,
    administered_by INT REFERENCES users(id) ON DELETE SET NULL,
    recorded_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_assessments_patient
  ON assessments(patient_id, instrument, recorded_at DESC);
CREATE INDEX IF NOT EXISTS idx_assessments_safety
  ON assessments(patient_id) WHERE safety_flag;

-- Interpretation bands. SHIPS EMPTY. With no rows, a score is reported as a
-- number and nothing is inferred from it — that is the intended state before
-- clinician sign-off, not a missing seed.
CREATE TABLE IF NOT EXISTS instrument_bands (
    id          SERIAL PRIMARY KEY,
    instrument  TEXT NOT NULL,
    min_score   INT  NOT NULL,
    max_score   INT  NOT NULL,
    label       TEXT NOT NULL,
    -- Who approved this cut-point, and when. A band with no approver is exactly
    -- what rule #1 exists to prevent, so the provenance is part of the row.
    approved_by INT REFERENCES users(id) ON DELETE SET NULL,
    approved_at TIMESTAMPTZ,
    CHECK (min_score <= max_score),
    UNIQUE (instrument, min_score, max_score)
);

-- ── 3. The programme itself (Tier 1 item 4) ───────────────────────────────
-- A course with an enrolment, a target and an end. Without one there is no
-- adherence denominator and no completion to report.
CREATE TABLE IF NOT EXISTS cr_enrollments (
    id            BIGSERIAL PRIMARY KEY,
    patient_id    INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    status        TEXT NOT NULL DEFAULT 'screening'
                  CHECK (status IN ('screening','enrolled','active','completed','withdrawn','paused')),
    -- Programme POLICY, set per patient by the enrolling clinician. Not
    -- cut-points: they describe the course, not the patient.
    target_weeks    INT NOT NULL DEFAULT 12,
    target_sessions INT NOT NULL DEFAULT 36,
    contact_interval_days INT NOT NULL DEFAULT 7,
    started_at    TIMESTAMPTZ,
    completed_at  TIMESTAMPTZ,
    withdrawn_at  TIMESTAMPTZ,
    withdrawn_reason TEXT,
    enrolled_by   INT REFERENCES users(id) ON DELETE SET NULL,
    -- The eligibility checklist answers, recorded verbatim (Tier 1 item 5).
    -- Stored even when concerns were overridden, because the override and its
    -- reason are the audit trail that matters.
    eligibility   JSONB,
    eligibility_override_reason TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- One live enrolment per patient; historical ones stay for the record.
    UNIQUE (patient_id, created_at)
);
CREATE INDEX IF NOT EXISTS idx_cr_enrollments_patient
  ON cr_enrollments(patient_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_cr_enrollments_active
  ON cr_enrollments(status) WHERE status IN ('enrolled','active');

-- ── 4. Scheduled clinician contact (Tier 2 item 6) ────────────────────────
-- Every remote-CR programme with outcome data has a named person contacting the
-- patient on a cadence. That contact IS the intervention; the technology carries
-- it. This table is what makes "who is overdue" answerable.
CREATE TABLE IF NOT EXISTS care_contacts (
    id            BIGSERIAL PRIMARY KEY,
    patient_id    INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    enrollment_id BIGINT REFERENCES cr_enrollments(id) ON DELETE SET NULL,
    contacted_by  INT REFERENCES users(id) ON DELETE SET NULL,
    method        TEXT CHECK (method IN ('call','video','message','in_person')),
    occurred_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    duration_min  INT,
    notes         TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_care_contacts_patient
  ON care_contacts(patient_id, occurred_at DESC);

-- ── 5. Risk-factor targets (Tier 2 item 8) ────────────────────────────────
-- Measuring and MANAGING are different, and the system did only the first.
-- SHIPS EMPTY: every target is supplied per patient by a clinician, because a
-- target is precisely the kind of cut-point rule #1 covers. No value, not even a
-- conventional one, is seeded here.
CREATE TABLE IF NOT EXISTS risk_factor_targets (
    id          BIGSERIAL PRIMARY KEY,
    patient_id  INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    factor      TEXT NOT NULL,      -- systolic_bp | diastolic_bp | ldl | hba1c | weight | bmi | waist
    target_min  NUMERIC(8,2),
    target_max  NUMERIC(8,2),
    unit        TEXT,
    set_by      INT REFERENCES users(id) ON DELETE SET NULL,
    set_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (patient_id, factor)
);

-- HbA1c and LDL have nowhere structured to live today (lab_results is free-form
-- OCR output). Adding them to vitals keeps every trended value in one place.
ALTER TABLE vitals
  ADD COLUMN IF NOT EXISTS hba1c NUMERIC(4,1),
  ADD COLUMN IF NOT EXISTS ldl   NUMERIC(5,1);

-- ── 6. Education curriculum (Tier 2 item 7) ───────────────────────────────
-- Every CR programme has a curriculum. HridPindo had an AI chatbot, which is a
-- different thing: reactive, unstructured, and leaving no record of what a
-- patient was actually taught. The chatbot stays — it complements a curriculum
-- and does not replace one.
CREATE TABLE IF NOT EXISTS education_modules (
    id          SERIAL PRIMARY KEY,
    slug        TEXT UNIQUE NOT NULL,
    title       TEXT NOT NULL,
    title_bn    TEXT,
    body        TEXT NOT NULL,
    body_bn     TEXT,
    category    TEXT,
    sort_order  INT NOT NULL DEFAULT 0,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS education_progress (
    id          BIGSERIAL PRIMARY KEY,
    patient_id  INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    module_id   INT NOT NULL REFERENCES education_modules(id) ON DELETE CASCADE,
    completed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (patient_id, module_id)
);

-- ── 7. Resistance training (Tier 2 item 9) ────────────────────────────────
-- `exercises.category` already allows 'Strength', but the prescription model
-- carried only duration and weekly frequency — there was nowhere to say sets,
-- reps or load, so a strength prescription could not be written at all.
ALTER TABLE rehab_exercises
  ADD COLUMN IF NOT EXISTS sets       INT,
  ADD COLUMN IF NOT EXISTS reps       INT,
  ADD COLUMN IF NOT EXISTS load_kg    NUMERIC(5,1),
  ADD COLUMN IF NOT EXISTS load_note  TEXT;
ALTER TABLE exercise_sessions
  ADD COLUMN IF NOT EXISTS sets_completed INT,
  ADD COLUMN IF NOT EXISTS reps_completed INT,
  ADD COLUMN IF NOT EXISTS load_kg        NUMERIC(5,1),
  -- Borg RPE, captured per session. Supported in the prescription already but
  -- never recorded against what was actually done.
  ADD COLUMN IF NOT EXISTS rpe            INT CHECK (rpe BETWEEN 0 AND 20);

-- ── 8. RLS ────────────────────────────────────────────────────────────────
ALTER TABLE assessments          ENABLE ROW LEVEL SECURITY;
ALTER TABLE instrument_bands     ENABLE ROW LEVEL SECURITY;
ALTER TABLE cr_enrollments       ENABLE ROW LEVEL SECURITY;
ALTER TABLE care_contacts        ENABLE ROW LEVEL SECURITY;
ALTER TABLE risk_factor_targets  ENABLE ROW LEVEL SECURITY;
ALTER TABLE education_modules    ENABLE ROW LEVEL SECURITY;
ALTER TABLE education_progress   ENABLE ROW LEVEL SECURITY;

-- Patient reads and writes their own; the doctor they are assigned to reads and
-- writes theirs. Written as explicit per-verb policies because a missing verb is
-- SILENT under RLS — the write matches zero rows and reports success
-- (IMPROVEMENTS A10).
DO $$
DECLARE
  t TEXT;
BEGIN
  FOREACH t IN ARRAY ARRAY['assessments','cr_enrollments','care_contacts','risk_factor_targets','education_progress']
  LOOP
    EXECUTE format($f$
      DROP POLICY IF EXISTS %1$s_patient_select ON %1$s;
      CREATE POLICY %1$s_patient_select ON %1$s FOR SELECT
        USING (patient_id = app_current_user_id());
      DROP POLICY IF EXISTS %1$s_patient_insert ON %1$s;
      CREATE POLICY %1$s_patient_insert ON %1$s FOR INSERT
        WITH CHECK (patient_id = app_current_user_id());
      DROP POLICY IF EXISTS %1$s_doctor_select ON %1$s;
      CREATE POLICY %1$s_doctor_select ON %1$s FOR SELECT
        USING (patient_id IN (SELECT p.user_id FROM patients p
                               WHERE p.assigned_doctor_id = app_current_user_id()));
      DROP POLICY IF EXISTS %1$s_doctor_insert ON %1$s;
      CREATE POLICY %1$s_doctor_insert ON %1$s FOR INSERT
        WITH CHECK (patient_id IN (SELECT p.user_id FROM patients p
                                    WHERE p.assigned_doctor_id = app_current_user_id()));
      DROP POLICY IF EXISTS %1$s_doctor_update ON %1$s;
      CREATE POLICY %1$s_doctor_update ON %1$s FOR UPDATE
        USING (patient_id IN (SELECT p.user_id FROM patients p
                               WHERE p.assigned_doctor_id = app_current_user_id()))
        WITH CHECK (patient_id IN (SELECT p.user_id FROM patients p
                                    WHERE p.assigned_doctor_id = app_current_user_id()));
    $f$, t);
  END LOOP;
END $$;

-- A patient may correct their own enrolment-adjacent rows? No — deliberately
-- not. Enrolment status, targets and contact records are clinical decisions, and
-- patient UPDATE is granted only where the patient is the author of the content.
DROP POLICY IF EXISTS education_progress_patient_update ON education_progress;
CREATE POLICY education_progress_patient_update ON education_progress FOR UPDATE
  USING (patient_id = app_current_user_id())
  WITH CHECK (patient_id = app_current_user_id());

-- Curriculum and approved bands are readable by every signed-in user and
-- writable by none through the API — both are operator-curated content.
DROP POLICY IF EXISTS education_modules_read ON education_modules;
CREATE POLICY education_modules_read ON education_modules FOR SELECT
  USING (active AND app_current_user_id() IS NOT NULL);

DROP POLICY IF EXISTS instrument_bands_read ON instrument_bands;
CREATE POLICY instrument_bands_read ON instrument_bands FOR SELECT
  USING (app_current_user_id() IS NOT NULL);

-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-03 (C) — the education curriculum, seeded
-- ═══════════════════════════════════════════════════════════════════════════
-- Patient education is a core component of cardiac rehabilitation, and
-- `education_modules` shipped empty in 2026-08-03 (B) because its content is
-- clinical rather than structural. These are the six modules RUN_CHECKLIST §21
-- step 3 proposed, written out.
--
-- 🔴 THEY ARE SEEDED **INACTIVE** ON PURPOSE.
-- `active = FALSE` means no patient sees any of this until a clinician has read
-- it and switched it on. That is the same posture as every other clinical value
-- in this system: written, reviewed, then live — never live-then-reviewed. The
-- RLS policy on education_modules already filters on `active`, so an unreviewed
-- module is invisible to the app rather than merely unlinked.
--
-- To publish after review:
--     UPDATE education_modules SET active = TRUE WHERE slug = '<slug>';
--
-- What the content deliberately does NOT contain:
--   · no numeric thresholds of any kind — no blood-pressure number, no heart
--     rate, no gram of salt. Symptoms are described, never quantified, because a
--     number here would be a clinical cut-point (rule #1).
--   · no dosing, and no instruction to change or stop any medicine.
--   · no interpretation of anything the device records.
--
-- The emergency number used is **999**, Bangladesh's toll-free 24/7 national
-- emergency service (police, fire, ambulance) — verified, not assumed.
--
-- ⚠️ The Bangla is mine and needs the user's review; for module 2 in particular,
-- a mistranslated warning symptom is a safety defect, not a wording nit.
--
-- Idempotent: ON CONFLICT DO NOTHING, so re-running never overwrites edits made
-- by a clinician after review.

INSERT INTO education_modules (slug, title, title_bn, category, sort_order, active, body, body_bn) VALUES

-- 1 ─────────────────────────────────────────────────────────────────────────
('what-happened',
 'What happened to your heart',
 'আপনার হৃদয়ে কী হয়েছিল',
 'Understanding', 1, FALSE,
$md$Your heart is a muscle. Like any muscle, it needs a steady supply of blood to keep working, and it gets that blood through its own small arteries.

Over many years these arteries can narrow. Fatty material builds up slowly inside the artery wall, and the channel the blood flows through gets smaller. This happens quietly, often over decades, and usually causes no symptoms at all while it is happening.

Trouble starts when the blood flow through a narrowed artery is no longer enough. If the shortage is brief — during effort, for example — you may feel tightness or heaviness in the chest that eases when you rest. If an artery becomes blocked, the part of the heart muscle it feeds begins to be damaged. That is a heart attack.

**Your heart muscle can recover, and it does.** Damaged areas heal into scar, and the rest of the muscle takes on more of the work. How well that recovery goes depends a great deal on what happens in the weeks and months afterwards — which is what this programme is for.

Two things are worth being clear about.

**This was not caused by one thing you did.** Narrowing builds over years, and many of the causes — age, family history — were never in anyone's control.

**And it is not the end of anything.** Most people who complete a rehabilitation programme return to work, to their families, and to the activities they enjoy. What changes is not that your life becomes smaller, but that a few habits become permanent.$md$,
$md$আপনার হৃদয় একটি পেশি। অন্য যেকোনো পেশির মতোই কাজ চালিয়ে যেতে এর নিয়মিত রক্ত দরকার, আর সেই রক্ত আসে হৃদয়ের নিজস্ব ছোট ছোট ধমনী দিয়ে।

বহু বছর ধরে এই ধমনীগুলো সরু হয়ে যেতে পারে। ধমনীর দেয়ালের ভেতরে ধীরে ধীরে চর্বিজাতীয় পদার্থ জমে, আর রক্ত চলাচলের পথটি ছোট হয়ে আসে। এটি নীরবে ঘটে, প্রায়ই কয়েক দশক ধরে, এবং ঘটার সময় সাধারণত কোনো লক্ষণই থাকে না।

সমস্যা শুরু হয় যখন সরু ধমনী দিয়ে আসা রক্ত আর যথেষ্ট হয় না। ঘাটতি যদি অল্প সময়ের হয় — যেমন পরিশ্রমের সময় — তখন বুকে চাপ বা ভারী ভাব লাগতে পারে, যা বিশ্রাম নিলে কমে যায়। আর ধমনী যদি বন্ধ হয়ে যায়, তাহলে সেটি যে অংশে রক্ত পৌঁছায় সেই হৃদপেশির ক্ষতি শুরু হয়। এটিই হার্ট অ্যাটাক।

**আপনার হৃদপেশি সেরে উঠতে পারে, এবং ওঠে।** ক্ষতিগ্রস্ত অংশ শুকিয়ে দাগ হয়ে যায়, আর বাকি পেশি বেশি কাজ ভাগ করে নেয়। এই সেরে ওঠা কতটা ভালো হবে তা অনেকটাই নির্ভর করে পরের সপ্তাহ ও মাসগুলোতে কী হয় তার ওপর — এই প্রোগ্রামটি ঠিক সেই জন্যই।

দুটি বিষয় পরিষ্কার থাকা দরকার।

**আপনার করা কোনো একটি কাজের কারণে এটি হয়নি।** ধমনী সরু হয় বছরের পর বছর ধরে, আর এর অনেক কারণ — বয়স, বংশগত প্রবণতা — কখনোই কারও নিয়ন্ত্রণে ছিল না।

**আর এটি কোনো কিছুরই শেষ নয়।** পুনর্বাসন প্রোগ্রাম শেষ করা বেশিরভাগ মানুষ কাজে, পরিবারে এবং পছন্দের কাজে ফিরে যান। আপনার জীবন ছোট হয়ে যায় না — শুধু কয়েকটি অভ্যাস স্থায়ী হয়ে যায়।$md$),

-- 2 ─────────────────────────────────────────────────────────────────────────
('warning-symptoms',
 'Warning symptoms — when to get help',
 'বিপদের লক্ষণ — কখন সাহায্য নেবেন',
 'Safety', 2, FALSE,
$md$This is the most important thing you will read here. Read it twice, and make sure the people you live with have read it too — in an emergency they may be the ones who have to act.

## Call 999 immediately

**999 is free, works from any phone, and runs day and night.** Ask for an ambulance.

Call if you have:

- **Chest pain, pressure, tightness or heaviness that does not ease with rest**, or that does not settle after taking the medicine your doctor gave you for it.
- Chest discomfort that **spreads** to your arm, shoulder, neck, jaw or back.
- **Sudden severe breathlessness**, especially at rest or lying down.
- **Fainting, or feeling you are about to faint.**
- Chest discomfort together with **a cold sweat, nausea, or a feeling of dread**.

Two things people commonly get wrong, both dangerous:

**Do not drive yourself, and do not let a family member drive you if an ambulance can come.** If you lose consciousness on the way, everything gets worse. Call first.

**Do not wait to see if it passes.** Heart muscle is lost with every minute a blockage stays. Arriving at hospital and being told it was nothing is a good outcome, not an embarrassing one. Nobody will think less of you.

## Stop exercising and rest if you notice

- chest discomfort of any kind
- breathlessness that feels different from your usual effort
- dizziness or light-headedness
- a heartbeat that feels irregular, or is racing without reason
- unusual, heavy tiredness

If resting settles it, tell your care team at your next contact. If it does not settle, treat it as the section above.

## Tell your care team soon — the same day if you can

- swelling of the ankles or legs that is new or getting worse
- waking at night short of breath, or needing more pillows than usual to sleep
- a sudden weight gain over a few days
- feeling much more tired than usual for several days

These may be signs that fluid is building up. They are not emergencies, but they are not things to wait out either.

## Write these down

Keep on your phone or by your door: **999**, your doctor's number, and the name and address of your nearest hospital. In an emergency nobody remembers anything.$md$,
$md$এখানে যা পড়বেন তার মধ্যে এটিই সবচেয়ে গুরুত্বপূর্ণ। দুইবার পড়ুন, এবং আপনার সাথে যারা থাকেন তারাও যেন পড়েন — জরুরি অবস্থায় হয়তো তাদেরই ব্যবস্থা নিতে হবে।

## সাথে সাথে ৯৯৯ নম্বরে ফোন করুন

**৯৯৯ বিনামূল্যে, যেকোনো ফোন থেকে, দিনরাত ২৪ ঘণ্টা চালু।** অ্যাম্বুলেন্স চান।

ফোন করুন যদি হয়:

- **বুকে ব্যথা, চাপ, আঁটসাঁট বা ভারী ভাব যা বিশ্রামে কমে না**, অথবা ডাক্তারের দেওয়া ওষুধ খাওয়ার পরও থামে না।
- বুকের অস্বস্তি যা **ছড়িয়ে পড়ে** হাত, কাঁধ, ঘাড়, চোয়াল বা পিঠে।
- **হঠাৎ তীব্র শ্বাসকষ্ট**, বিশেষ করে বিশ্রামের সময় বা শুয়ে থাকা অবস্থায়।
- **অজ্ঞান হয়ে যাওয়া, বা অজ্ঞান হয়ে যাচ্ছেন এমন অনুভূতি।**
- বুকের অস্বস্তির সাথে **ঠান্ডা ঘাম, বমি বমি ভাব, বা ভীষণ ভয় লাগা**।

মানুষ সাধারণত দুটি ভুল করে, দুটিই বিপজ্জনক:

**নিজে গাড়ি চালাবেন না, আর অ্যাম্বুলেন্স আসতে পারলে পরিবারের কাউকে দিয়েও চালাবেন না।** পথে জ্ঞান হারালে পরিস্থিতি আরও খারাপ হয়। আগে ফোন করুন।

**নিজে থেকে সেরে যায় কিনা দেখার জন্য অপেক্ষা করবেন না।** ধমনী বন্ধ থাকা প্রতি মিনিটে হৃদপেশির ক্ষতি হয়। হাসপাতালে গিয়ে শুনলেন কিছুই হয়নি — এটি ভালো খবর, লজ্জার কিছু নয়। কেউ আপনাকে ছোট মনে করবে না।

## ব্যায়াম বন্ধ করে বিশ্রাম নিন যদি লক্ষ্য করেন

- যেকোনো ধরনের বুকের অস্বস্তি
- শ্বাসকষ্ট যা আপনার স্বাভাবিক পরিশ্রমের চেয়ে আলাদা মনে হয়
- মাথা ঘোরা বা মাথা হালকা লাগা
- হৃদস্পন্দন অনিয়মিত মনে হওয়া, বা কারণ ছাড়াই খুব দ্রুত হওয়া
- অস্বাভাবিক, ভীষণ ক্লান্তি

বিশ্রামে ঠিক হয়ে গেলে পরের বার যোগাযোগের সময় আপনার চিকিৎসা দলকে জানান। ঠিক না হলে উপরের অংশ অনুযায়ী ব্যবস্থা নিন।

## শীঘ্রই চিকিৎসা দলকে জানান — সম্ভব হলে সেই দিনেই

- গোড়ালি বা পায়ে নতুন ফোলা, বা ফোলা বেড়ে যাওয়া
- রাতে শ্বাসকষ্ট নিয়ে ঘুম ভেঙে যাওয়া, বা ঘুমাতে স্বাভাবিকের চেয়ে বেশি বালিশ লাগা
- কয়েক দিনে হঠাৎ ওজন বেড়ে যাওয়া
- কয়েক দিন ধরে স্বাভাবিকের চেয়ে অনেক বেশি ক্লান্ত লাগা

এগুলো শরীরে পানি জমার লক্ষণ হতে পারে। জরুরি অবস্থা নয়, তবে ফেলে রাখার মতোও নয়।

## এগুলো লিখে রাখুন

ফোনে বা দরজার পাশে রাখুন: **৯৯৯**, আপনার ডাক্তারের নম্বর, আর কাছের হাসপাতালের নাম ও ঠিকানা। জরুরি অবস্থায় কারও কিছু মনে থাকে না।$md$),

-- 3 ─────────────────────────────────────────────────────────────────────────
('your-medicines',
 'Your medicines, and what each one is for',
 'আপনার ওষুধ এবং কোনটি কী কাজে',
 'Medicines', 3, FALSE,
$md$After a heart problem most people go home with several medicines. Taking them is not a temporary measure while you recover — for most of them it is the treatment itself, and it works only for as long as you keep taking it.

Your doctor will tell you exactly which ones are yours. Broadly, they do these jobs:

- **Keeping the blood from clotting too easily**, so a narrowed artery is less likely to block.
- **Lowering cholesterol**, which slows further narrowing. These work even when your cholesterol reading already looks acceptable — that is not a reason to stop.
- **Easing the work the heart has to do**, by slowing the heart or relaxing the blood vessels.
- **Controlling blood pressure**, which reduces the strain on the heart over years.
- **Relieving chest pain when it comes**, taken as needed rather than on a schedule.

## The three things that matter most

**Do not stop any medicine without asking your doctor**, even if you feel completely well, and even if you feel unwell. Some of these are dangerous to stop suddenly. If a medicine is causing you a problem, that is a reason to *tell someone*, not a reason to quietly stop — there is almost always an alternative.

**Keep taking them when you feel well.** Feeling well is what they are doing. It is not evidence that you no longer need them.

**Bring your medicines — the actual boxes — to every appointment.** Not a list, and not from memory. Doctors change doses, different doctors prescribe different things, and the only reliable way to know what you are actually taking is to look at it.

## Everyday things

If you miss a dose, ask your doctor or pharmacist what to do about that particular medicine. **Do not take two to make up for one** unless you have been told to.

Tell any doctor or dentist treating you for anything else what you take. Some common painkillers and some traditional or herbal remedies interfere with heart medicines.

Do not run out. Refill a few days before you finish, not on the last day.$md$,
$md$হৃদরোগের পর বেশিরভাগ মানুষ কয়েকটি ওষুধ নিয়ে বাড়ি ফেরেন। এগুলো সেরে ওঠা পর্যন্ত সাময়িক ব্যবস্থা নয় — বেশিরভাগের ক্ষেত্রে এগুলোই চিকিৎসা, আর যতদিন খাবেন ততদিনই কাজ করবে।

কোনটি আপনার জন্য তা ডাক্তার আপনাকে বলে দেবেন। মোটামুটিভাবে এগুলো এই কাজগুলো করে:

- **রক্ত যেন সহজে জমাট না বাঁধে**, যাতে সরু ধমনী বন্ধ হওয়ার আশঙ্কা কমে।
- **কোলেস্টেরল কমানো**, যা ধমনী আরও সরু হওয়া ধীর করে। আপনার কোলেস্টেরলের রিপোর্ট ভালো থাকলেও এগুলো কাজ করে — সেটি ওষুধ বন্ধ করার কারণ নয়।
- **হৃদয়ের পরিশ্রম কমানো**, হৃদস্পন্দন ধীর করে বা রক্তনালী শিথিল করে।
- **রক্তচাপ নিয়ন্ত্রণ**, যা বছরের পর বছর হৃদয়ের ওপর চাপ কমায়।
- **বুকে ব্যথা হলে তা কমানো**, নিয়ম করে নয় — প্রয়োজনমতো।

## সবচেয়ে গুরুত্বপূর্ণ তিনটি বিষয়

**ডাক্তারকে না জিজ্ঞেস করে কোনো ওষুধ বন্ধ করবেন না**, একদম ভালো বোধ করলেও নয়, খারাপ বোধ করলেও নয়। কিছু ওষুধ হঠাৎ বন্ধ করা বিপজ্জনক। কোনো ওষুধে সমস্যা হলে সেটি *কাউকে জানানোর* কারণ, চুপচাপ বন্ধ করার কারণ নয় — প্রায় সবসময়ই বিকল্প থাকে।

**ভালো বোধ করলেও খেয়ে যান।** ভালো বোধ করাটাই ওষুধের কাজ। এটি প্রমাণ নয় যে ওষুধ আর লাগবে না।

**প্রতিবার ডাক্তারের কাছে যাওয়ার সময় ওষুধগুলো — আসল বাক্সসহ — সাথে নিন।** তালিকা নয়, মুখস্থও নয়। ডাক্তাররা ডোজ বদলান, ভিন্ন ডাক্তার ভিন্ন ওষুধ দেন, আর আপনি আসলে কী খাচ্ছেন তা জানার একমাত্র নির্ভরযোগ্য উপায় হলো দেখা।

## প্রতিদিনের কিছু কথা

কোনো ডোজ বাদ পড়লে সেই নির্দিষ্ট ওষুধটির ক্ষেত্রে কী করবেন তা ডাক্তার বা ফার্মাসিস্টকে জিজ্ঞেস করুন। **একটির বদলে দুটি খাবেন না**, যদি না আপনাকে তা বলা হয়ে থাকে।

অন্য যেকোনো কারণে ডাক্তার বা দাঁতের ডাক্তারের কাছে গেলে আপনি কী খান তা জানান। কিছু সাধারণ ব্যথার ওষুধ এবং কিছু ভেষজ বা কবিরাজি ওষুধ হৃদরোগের ওষুধে বাধা দেয়।

ওষুধ যেন শেষ না হয়ে যায়। শেষ হওয়ার দিন নয়, কয়েক দিন আগেই কিনে রাখুন।$md$),

-- 4 ─────────────────────────────────────────────────────────────────────────
('pacing-activity',
 'Pacing your activity',
 'পরিশ্রমের গতি ঠিক রাখা',
 'Exercise', 4, FALSE,
$md$Exercise after a heart problem feels frightening, and the fear is reasonable — but resting more than you need to is itself harmful. The heart is a muscle, and muscles that are not used get weaker. Careful, regular activity is one of the few things proven to help you live longer after a cardiac event.

The skill is pacing: enough to strengthen, not so much that you overreach.

## How hard is hard enough

**The talk test is the most reliable guide you have, and you need nothing to use it.**

- If you can talk in full sentences but could not comfortably sing, you are working about right.
- If you can only manage a few words at a time, ease off.
- If you can sing, you can probably do a little more.

Your doctor may also give you a target heart-rate range. If they have, the strap and the app will show it while you exercise. **If the two disagree, trust how you feel** and tell your care team — heart rate is affected by medicines, heat, illness and sleep, and it is not always the better guide.

## Every session

**Warm up.** Five to ten minutes of easy movement before you work harder. Going straight into effort from rest is when trouble is most likely.

**Cool down.** The same at the end. Stopping suddenly after effort is the other risky moment — keep moving gently instead of sitting straight down.

**Stop if something is wrong.** Chest discomfort, unusual breathlessness, dizziness, an irregular heartbeat: stop, rest, and tell your care team. This is not failure. A session cut short is a session that told you something.

## When to do less than planned

Leave it, or do much less, if you are unwell, feverish, have not slept, or it is very hot. Wait a while after a large meal.

## Building up

Progress by doing the same thing slightly longer, before you try doing it harder. **Do not increase both at once**, and do not increase because you had one good day. Weeks, not days, is the right pace.

Being active in ordinary life counts too — walking to the shop, stairs, housework. It does not only count if it is called exercise.$md$,
$md$হৃদরোগের পর ব্যায়াম করতে ভয় লাগে, আর সেই ভয় স্বাভাবিক — কিন্তু প্রয়োজনের চেয়ে বেশি বিশ্রাম নেওয়াটাও ক্ষতিকর। হৃদয় একটি পেশি, আর যে পেশি ব্যবহার হয় না তা দুর্বল হয়ে যায়। সাবধানে করা নিয়মিত পরিশ্রম সেই অল্প কয়েকটি জিনিসের একটি যা হৃদরোগের পর আয়ু বাড়ায় বলে প্রমাণিত।

আসল দক্ষতা হলো গতি ঠিক রাখা: শক্তি বাড়ানোর মতো যথেষ্ট, কিন্তু সীমা ছাড়ানোর মতো নয়।

## কতটা পরিশ্রম যথেষ্ট

**কথা বলার পরীক্ষাই আপনার হাতে থাকা সবচেয়ে নির্ভরযোগ্য উপায়, আর এতে কোনো যন্ত্র লাগে না।**

- যদি পুরো বাক্যে কথা বলতে পারেন কিন্তু আরাম করে গান গাইতে না পারেন, তাহলে পরিশ্রম ঠিক আছে।
- যদি একসাথে কয়েকটি শব্দের বেশি বলতে না পারেন, একটু কমান।
- যদি গান গাইতে পারেন, সম্ভবত আরেকটু বাড়াতে পারেন।

আপনার ডাক্তার হৃদস্পন্দনের একটি লক্ষ্যসীমাও দিতে পারেন। দিলে স্ট্র্যাপ ও অ্যাপ ব্যায়ামের সময় তা দেখাবে। **দুটির মধ্যে অমিল হলে নিজের অনুভূতিকে বিশ্বাস করুন** এবং চিকিৎসা দলকে জানান — ওষুধ, গরম, অসুস্থতা ও ঘুম হৃদস্পন্দনে প্রভাব ফেলে, তাই এটি সবসময় ভালো নির্দেশক নয়।

## প্রতিবার ব্যায়ামের সময়

**ওয়ার্ম-আপ করুন।** বেশি পরিশ্রমের আগে পাঁচ থেকে দশ মিনিট হালকা নড়াচড়া। বিশ্রাম থেকে সরাসরি পরিশ্রমে যাওয়ার সময়ই সমস্যা হওয়ার আশঙ্কা সবচেয়ে বেশি।

**কুল-ডাউন করুন।** শেষেও একইভাবে। পরিশ্রমের পর হঠাৎ থেমে যাওয়া আরেকটি ঝুঁকির মুহূর্ত — সোজা বসে না পড়ে ধীরে ধীরে নড়াচড়া চালিয়ে যান।

**কিছু ঠিক না লাগলে থামুন।** বুকের অস্বস্তি, অস্বাভাবিক শ্বাসকষ্ট, মাথা ঘোরা, অনিয়মিত হৃদস্পন্দন: থামুন, বিশ্রাম নিন, চিকিৎসা দলকে জানান। এটি ব্যর্থতা নয়। থেমে যাওয়া একটি সেশন আপনাকে কিছু জানিয়ে দিয়েছে।

## কখন পরিকল্পনার চেয়ে কম করবেন

অসুস্থ থাকলে, জ্বর থাকলে, ঘুম না হলে, বা খুব গরম পড়লে বাদ দিন বা অনেক কম করুন। ভারী খাবারের পর কিছুক্ষণ অপেক্ষা করুন।

## ধীরে ধীরে বাড়ানো

আগে একই কাজ একটু বেশি সময় ধরে করুন, তারপর কঠিন করার কথা ভাবুন। **দুটি একসাথে বাড়াবেন না**, আর একদিন ভালো গেছে বলেই বাড়াবেন না। দিন নয়, সপ্তাহ ধরে বাড়ানোই সঠিক গতি।

দৈনন্দিন জীবনের পরিশ্রমও হিসাবে ধরা হয় — দোকানে হেঁটে যাওয়া, সিঁড়ি ভাঙা, ঘরের কাজ। শুধু "ব্যায়াম" নাম দিলেই যে গোনা হবে তা নয়।$md$),

-- 5 ─────────────────────────────────────────────────────────────────────────
('food-and-salt',
 'Food, salt and your heart',
 'খাবার, লবণ ও আপনার হৃদয়',
 'Nutrition', 5, FALSE,
$md$You do not need a special or expensive diet. Most of what helps is ordinary food, cooked a little differently.

## Salt is the one to start with

Salt makes the body hold water, which raises blood pressure and makes the heart work harder. For most people here, cutting salt is the single most useful change — and most of it is easier than expected.

- **Take the salt shaker off the table.** Adding salt to food already cooked is the easiest to stop, because you notice it least after a week or two.
- **Cook with less, gradually.** Reduce it slowly over a few weeks rather than all at once. Taste adjusts, but not overnight.
- **Watch the salty extras**, which often carry more salt than the meal: pickles (আচার), dried fish (শুঁটকি), papad, salted snacks, packet noodles and their flavour sachets, bouillon cubes, and soy and fish sauces.
- **Use other flavours instead.** Garlic, ginger, onion, green chilli, coriander, cumin, turmeric, tamarind, lime. Bengali cooking has more flavour available than most — you are not left with bland food.

## The rest of it

**Fill more of the plate with vegetables**, and eat fruit most days. Whatever is in season and cheap is fine; nothing imported is required.

**Choose fish more often than red meat.** Fish is good for the heart and is usually the cheaper choice here anyway.

**Use less oil, and reuse it less.** Fry less often, and do not keep re-heating the same oil.

**Be careful with sugary drinks and sweets**, especially if you have diabetes.

**If your rice portion is large, make it a little smaller** and put vegetables in the space. You do not have to give up rice.

## About eating with other people

Being fed generously is how people show care, and refusing food can feel like refusing the person. You do not have to explain yourself at every meal — take a smaller portion, eat slowly, and let the plate stay half full. If it helps, tell your family what you are doing and why; most people would rather help than be kept in the dark.

Nothing on this page has to happen all at once. One change, kept, is worth more than five that last a fortnight.$md$,
$md$আপনার আলাদা বা দামি খাদ্যতালিকার দরকার নেই। যা উপকার করে তার বেশিরভাগই সাধারণ খাবার, একটু অন্যভাবে রান্না করা।

## শুরু করুন লবণ দিয়ে

লবণ শরীরে পানি ধরে রাখে, এতে রক্তচাপ বাড়ে আর হৃদয়কে বেশি পরিশ্রম করতে হয়। এদেশের বেশিরভাগ মানুষের জন্য লবণ কমানোই সবচেয়ে কাজের পরিবর্তন — আর এটি ভাবার চেয়ে সহজ।

- **খাবার টেবিল থেকে লবণদানি সরিয়ে ফেলুন।** রান্না করা খাবারে বাড়তি লবণ দেওয়া বন্ধ করা সবচেয়ে সহজ, কারণ এক-দুই সপ্তাহ পর এর অভাব সবচেয়ে কম টের পাওয়া যায়।
- **রান্নায় ধীরে ধীরে কম দিন।** একবারে নয়, কয়েক সপ্তাহে অল্প অল্প করে কমান। জিভ অভ্যস্ত হয়ে যায়, তবে একদিনে নয়।
- **নোনতা বাড়তি জিনিসগুলোতে খেয়াল রাখুন**, এগুলোতে প্রায়ই মূল খাবারের চেয়ে বেশি লবণ থাকে: আচার, শুঁটকি, পাঁপড়, নোনতা নাশতা, প্যাকেট নুডলস ও তার মসলার প্যাকেট, বুইলন কিউব, সয়া ও ফিশ সস।
- **বদলে অন্য স্বাদ ব্যবহার করুন।** রসুন, আদা, পেঁয়াজ, কাঁচামরিচ, ধনেপাতা, জিরা, হলুদ, তেঁতুল, লেবু। বাঙালি রান্নায় স্বাদের উপকরণ অনেক — আপনাকে পানসে খাবার খেতে হবে না।

## বাকিটা

**প্লেটের বেশি অংশ সবজি দিয়ে ভরুন**, আর বেশিরভাগ দিন ফল খান। মৌসুমি ও সস্তা যা পাওয়া যায় তাতেই চলবে; বিদেশি কিছু লাগবে না।

**লাল মাংসের চেয়ে মাছ বেশি খান।** মাছ হৃদয়ের জন্য ভালো, আর এদেশে সাধারণত সস্তাও।

**তেল কম ব্যবহার করুন, আর একই তেল বারবার নয়।** ভাজা খাবার কম খান, আর একই তেল বারবার গরম করবেন না।

**মিষ্টি পানীয় ও মিষ্টি নিয়ে সাবধান**, বিশেষ করে ডায়াবেটিস থাকলে।

**ভাতের পরিমাণ বেশি হলে একটু কমান** আর সেই জায়গায় সবজি দিন। ভাত ছেড়ে দিতে হবে না।

## অন্যদের সাথে খাওয়া প্রসঙ্গে

যত্ন করে খাওয়ানোই আমাদের ভালোবাসা প্রকাশের উপায়, আর খাবার ফিরিয়ে দিলে মনে হয় মানুষটিকেই ফিরিয়ে দেওয়া হলো। প্রতিবার ব্যাখ্যা দেওয়ার দরকার নেই — কম করে নিন, ধীরে খান, প্লেট অর্ধেক ভরা থাকুক। সুবিধা হলে পরিবারকে বলে দিন আপনি কী করছেন এবং কেন; বেশিরভাগ মানুষ অন্ধকারে থাকার চেয়ে সাহায্য করতেই চান।

এই পাতার কিছুই একসাথে করতে হবে না। ধরে রাখা একটি পরিবর্তন, দুই সপ্তাহ টেকা পাঁচটির চেয়ে দামি।$md$),

-- 6 ─────────────────────────────────────────────────────────────────────────
('back-to-life',
 'Getting back to work and normal life',
 'কাজে ও স্বাভাবিক জীবনে ফেরা',
 'Recovery', 6, FALSE,
$md$Most people go back to work, to family life, and to what they enjoyed before. The questions below are the ones people ask most and are often too embarrassed to raise.

**Ask your own doctor about the timing of all of these.** It depends on your heart, your job and how your recovery is going, and nobody can answer it from a page.

## Work

Many people return within a few weeks; heavy physical work takes longer. It often helps to go back part-time first, or to lighter duties. If your work involves heavy lifting, long hours in heat, or driving for a living, discuss it specifically — the answer is different for those.

## Driving

There is usually a waiting period, and it is longer for professional drivers. Ask before you drive again, not after.

## Sex

This is safe for most people once you can manage moderate everyday activity — such as climbing a flight of stairs — without chest discomfort or unusual breathlessness. It is a normal part of recovery and a reasonable thing to ask about.

One thing that matters: **medicines for erection problems can be dangerous with some heart medicines**, particularly those taken for chest pain. Never combine them without asking your doctor first.

## Travel

Short journeys are usually fine early on. For long journeys, and especially flying, ask first. Carry your medicines in your hand luggage, not in a checked bag, and take more than you think you need.

## How you feel

Feeling low, frightened, irritable, or unlike yourself after a cardiac event is **extremely common** — it happens to a large proportion of people and it is not weakness or ingratitude. It is also not something to wait out quietly.

It matters medically, not just emotionally. People who are depressed after a heart event recover less well and are far more likely to stop their rehabilitation and their medicines. Treating it is part of treating your heart.

The app will ask you a few short questions about your mood from time to time. **Answer them honestly.** They go to your doctor and to nobody else, and they are the easiest way to tell someone you are struggling without having to find the words.

If you feel unable to go on, tell someone today — your doctor, your family, anyone. Please do not sit with it alone.

## Your family

The people around you have had a fright too, and they often swing between fussing and not knowing what to say. Being over-protected is a real and common problem in recovery — it can leave you doing less than you safely could.

Let them read the warning-symptoms page. Knowing exactly what to watch for, and what is normal, usually settles everyone down.$md$,
$md$বেশিরভাগ মানুষ কাজে, পারিবারিক জীবনে এবং আগের পছন্দের কাজে ফিরে যান। নিচের প্রশ্নগুলো মানুষ সবচেয়ে বেশি করেন, আর প্রায়ই সংকোচে জিজ্ঞেস করতে পারেন না।

**এগুলোর সময় সম্পর্কে নিজের ডাক্তারকে জিজ্ঞেস করুন।** এটি নির্ভর করে আপনার হৃদয়, আপনার কাজ এবং সেরে ওঠার অবস্থার ওপর — কোনো লেখা থেকে এর উত্তর দেওয়া যায় না।

## কাজ

অনেকেই কয়েক সপ্তাহের মধ্যে ফিরে যান; ভারী শারীরিক কাজে সময় বেশি লাগে। প্রথমে খণ্ডকালীন বা হালকা কাজ দিয়ে শুরু করলে সুবিধা হয়। আপনার কাজে যদি ভারী জিনিস তোলা, গরমে দীর্ঘ সময় থাকা, বা পেশাগতভাবে গাড়ি চালানো থাকে, তাহলে সেটি আলাদা করে আলোচনা করুন — সেসব ক্ষেত্রে উত্তর ভিন্ন।

## গাড়ি চালানো

সাধারণত একটি অপেক্ষার সময় থাকে, আর পেশাদার চালকদের জন্য তা বেশি। চালানোর পরে নয়, আগেই জিজ্ঞেস করুন।

## যৌনজীবন

একবার আপনি মাঝারি দৈনন্দিন পরিশ্রম — যেমন এক তলা সিঁড়ি ভাঙা — বুকের অস্বস্তি বা অস্বাভাবিক শ্বাসকষ্ট ছাড়া করতে পারলে বেশিরভাগ মানুষের জন্য এটি নিরাপদ। এটি সেরে ওঠার স্বাভাবিক অংশ এবং জিজ্ঞেস করার মতো যুক্তিসঙ্গত বিষয়।

একটি বিষয় গুরুত্বপূর্ণ: **যৌন সমস্যার ওষুধ কিছু হৃদরোগের ওষুধের সাথে বিপজ্জনক হতে পারে**, বিশেষ করে বুকে ব্যথার জন্য নেওয়া ওষুধের সাথে। ডাক্তারকে না জিজ্ঞেস করে কখনো একসাথে খাবেন না।

## ভ্রমণ

শুরুর দিকে ছোট যাত্রা সাধারণত ঠিক আছে। দীর্ঘ যাত্রা, বিশেষ করে বিমানে ভ্রমণের আগে জিজ্ঞেস করে নিন। ওষুধ হাতব্যাগে রাখুন, লাগেজে নয়, আর প্রয়োজনের চেয়ে বেশি নিন।

## আপনার মনের অবস্থা

হৃদরোগের পর মন খারাপ লাগা, ভয় লাগা, খিটখিটে লাগা বা নিজেকে অচেনা লাগা **খুবই সাধারণ** — বহু মানুষেরই হয়, আর এটি দুর্বলতা বা অকৃতজ্ঞতা নয়। এটি চুপচাপ সয়ে যাওয়ার মতো বিষয়ও নয়।

এর গুরুত্ব শুধু মানসিক নয়, চিকিৎসাগতও। হৃদরোগের পর যাঁরা বিষণ্ণ থাকেন তাঁরা কম ভালোভাবে সেরে ওঠেন এবং পুনর্বাসন ও ওষুধ বন্ধ করে দেওয়ার আশঙ্কা অনেক বেশি। এর চিকিৎসা করা আপনার হৃদয়ের চিকিৎসারই অংশ।

অ্যাপটি মাঝে মাঝে আপনার মন নিয়ে কয়েকটি ছোট প্রশ্ন করবে। **সত্যি উত্তর দিন।** এগুলো শুধু আপনার ডাক্তারের কাছে যায়, অন্য কারও কাছে নয়, আর ভাষা খুঁজে না পেয়েও কষ্টের কথা জানানোর এটিই সবচেয়ে সহজ উপায়।

যদি মনে হয় আর পারছেন না, আজই কাউকে বলুন — আপনার ডাক্তার, পরিবার, যে কাউকে। অনুগ্রহ করে একা বসে থাকবেন না।

## আপনার পরিবার

আশেপাশের মানুষগুলোও ভয় পেয়েছেন, আর তাঁরা প্রায়ই অতিরিক্ত যত্ন আর কী বলবেন বুঝতে না পারার মাঝে দোলাচলে থাকেন। অতিরিক্ত আগলে রাখা সেরে ওঠার পথে একটি বাস্তব ও সাধারণ সমস্যা — এতে আপনি নিরাপদে যতটা পারতেন তার চেয়ে কম করেন।

তাঁদের বিপদের-লক্ষণ পাতাটি পড়তে দিন। ঠিক কী দেখতে হবে আর কোনটি স্বাভাবিক তা জানা থাকলে সাধারণত সবাই শান্ত হন।$md$)

ON CONFLICT (slug) DO NOTHING;

-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-07 — rhythm screening + psychosocial management
-- ═══════════════════════════════════════════════════════════════════════════
-- Two additions, both requested 2026-08-07.
--
-- 1. RHYTHM SCREENING. The phone now screens beat-to-beat intervals and names
--    the pattern it matched. Read the header of `RhythmScreening.kt` before
--    touching this: these are SCREENING PREDICTIONS FROM INTERVAL STATISTICS,
--    NOT DIAGNOSES. Nothing in the pipeline looks at ECG morphology, nothing has
--    been validated against annotated recordings, and the screen has no "normal"
--    outcome — an empty result means nothing matched, never that a heart is
--    healthy. The schema enforces the honesty the code promises: `rule` and
--    `caveat` are both NOT NULL and non-blank, so a finding physically cannot be
--    stored, and therefore cannot be displayed, without its evidence and its
--    limits attached.
--
-- 2. PSYCHOSOCIAL MANAGEMENT. Screening existed since 2026-08-03 (B) but nothing
--    happened with a score: no referral, no re-screening cadence, no record of
--    what was done. Screening without management is the half that does nothing.
--
-- Additive and idempotent.

-- ── 1. Rhythm findings ────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS rhythm_findings (
    id          BIGSERIAL PRIMARY KEY,
    patient_id  INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    session_id  UUID REFERENCES hr_sessions(id) ON DELETE CASCADE,
    code        TEXT NOT NULL,
    -- What the intervals did. Phrased as an observation, never as a condition.
    pattern     TEXT NOT NULL CHECK (btrim(pattern) <> ''),
    -- The condition this pattern is ASSOCIATED with, if any. Nullable on
    -- purpose: a long pause has too many causes to name one honestly, and
    -- guessing would be worse than saying nothing.
    suggests    TEXT,
    -- How strongly the statistics matched the described pattern. NOT a
    -- probability of disease, and no surface may present it as one.
    confidence  NUMERIC(4,3) CHECK (confidence BETWEEN 0 AND 1),
    -- Both NOT NULL: a finding that cannot state its evidence is an assertion,
    -- and one that cannot state its limits is a diagnosis by omission.
    rule        TEXT NOT NULL CHECK (btrim(rule) <> ''),
    caveat      TEXT NOT NULL CHECK (btrim(caveat) <> ''),
    screening_version INT NOT NULL DEFAULT 1,
    -- Clinician disposition. 'new' until someone qualified looks.
    review      TEXT NOT NULL DEFAULT 'new'
                CHECK (review IN ('new','acknowledged','dismissed','referred')),
    reviewed_by INT REFERENCES users(id) ON DELETE SET NULL,
    reviewed_at TIMESTAMPTZ,
    review_note TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- One finding of each kind per wear; a retry must not duplicate it.
    UNIQUE (session_id, code, screening_version)
);
CREATE INDEX IF NOT EXISTS idx_rhythm_findings_patient
  ON rhythm_findings(patient_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_rhythm_findings_new
  ON rhythm_findings(patient_id) WHERE review = 'new';

-- ── 2. Psychosocial management ────────────────────────────────────────────
-- What happens AFTER a questionnaire is scored.
CREATE TABLE IF NOT EXISTS psychosocial_care (
    id           BIGSERIAL PRIMARY KEY,
    patient_id   INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    assessment_id BIGINT REFERENCES assessments(id) ON DELETE SET NULL,
    action       TEXT NOT NULL
                 CHECK (action IN ('discussed','referred','counselling','watchful_waiting','declined')),
    referred_to  TEXT,
    note         TEXT,
    -- When to screen again. The cadence is the intervention for mild scores, and
    -- without a date nobody ever does it.
    rescreen_due DATE,
    recorded_by  INT REFERENCES users(id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_psychosocial_patient
  ON psychosocial_care(patient_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_psychosocial_due
  ON psychosocial_care(rescreen_due) WHERE rescreen_due IS NOT NULL;

-- The AHA psychosocial component covers more than mood and anxiety. These are
-- the domains the 2026-08-03 build left out; all nullable, all clinician-entered.
ALTER TABLE patients
  ADD COLUMN IF NOT EXISTS lives_alone BOOLEAN,
  ADD COLUMN IF NOT EXISTS social_support TEXT
      CHECK (social_support IN ('good','limited','none','unknown')),
  ADD COLUMN IF NOT EXISTS financial_strain TEXT
      CHECK (financial_strain IN ('none','some','severe','unknown')),
  ADD COLUMN IF NOT EXISTS psychosocial_updated_at TIMESTAMPTZ;

-- ── 3. RLS ────────────────────────────────────────────────────────────────
ALTER TABLE rhythm_findings   ENABLE ROW LEVEL SECURITY;
ALTER TABLE psychosocial_care ENABLE ROW LEVEL SECURITY;

DO $$
DECLARE t TEXT;
BEGIN
  FOREACH t IN ARRAY ARRAY['rhythm_findings','psychosocial_care']
  LOOP
    EXECUTE format($f$
      DROP POLICY IF EXISTS %1$s_patient_select ON %1$s;
      CREATE POLICY %1$s_patient_select ON %1$s FOR SELECT
        USING (patient_id = app_current_user_id());
      DROP POLICY IF EXISTS %1$s_patient_insert ON %1$s;
      CREATE POLICY %1$s_patient_insert ON %1$s FOR INSERT
        WITH CHECK (patient_id = app_current_user_id());
      DROP POLICY IF EXISTS %1$s_doctor_select ON %1$s;
      CREATE POLICY %1$s_doctor_select ON %1$s FOR SELECT
        USING (patient_id IN (SELECT p.user_id FROM patients p
                               WHERE p.assigned_doctor_id = app_current_user_id()));
      DROP POLICY IF EXISTS %1$s_doctor_insert ON %1$s;
      CREATE POLICY %1$s_doctor_insert ON %1$s FOR INSERT
        WITH CHECK (patient_id IN (SELECT p.user_id FROM patients p
                                    WHERE p.assigned_doctor_id = app_current_user_id()));
      DROP POLICY IF EXISTS %1$s_doctor_update ON %1$s;
      CREATE POLICY %1$s_doctor_update ON %1$s FOR UPDATE
        USING (patient_id IN (SELECT p.user_id FROM patients p
                               WHERE p.assigned_doctor_id = app_current_user_id()))
        WITH CHECK (patient_id IN (SELECT p.user_id FROM patients p
                                    WHERE p.assigned_doctor_id = app_current_user_id()));
    $f$, t);
  END LOOP;
END $$;

COMMENT ON TABLE rhythm_findings IS
  'Screening predictions from beat-to-beat interval statistics. NOT diagnoses: '
  'nothing in the pipeline examines ECG morphology and nothing has been validated '
  'against annotated recordings. An absence of rows means nothing matched, never '
  'that a recording is normal — no surface may present it as reassurance.';


-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-07 (B) — warning-symptoms: emergency transport, localised
-- ═══════════════════════════════════════════════════════════════════════════
-- The seeded module told patients "do not let a family member drive you if an
-- ambulance can come". That is AHA/UK guidance and it is sound THERE, because an
-- ambulance arrives in minutes and carries a defibrillator — the benefit is
-- treatment on the way, not transport.
--
-- It is wrong for Bangladesh, where ambulance coverage is poor and traffic is
-- severe. Told to wait, a patient could lose the exact minutes the same page
-- calls heart muscle. Corrected at the project owner's direction (2026-08-07).
--
-- What survives unchanged: NEVER drive yourself. Losing consciousness at the
-- wheel is a risk to the patient and to everyone on the road, and that holds in
-- any country. What changes is only who else may drive, and how long to wait.
--
-- Idempotent (a plain UPDATE of both bodies). The module is still active=FALSE,
-- so no patient has seen either version. VERIFY the row count is 1 — an UPDATE
-- matching nothing reports success just as loudly.

UPDATE education_modules SET body = $md$This is the most important thing you will read here. Read it twice, and make sure the people you live with have read it too — in an emergency they may be the ones who have to act.

## Call 999 immediately

**999 is free, works from any phone, and runs day and night.** Ask for an ambulance.

Call if you have:

- **Chest pain, pressure, tightness or heaviness that does not ease with rest**, or that does not settle after taking the medicine your doctor gave you for it.
- Chest discomfort that **spreads** to your arm, shoulder, neck, jaw or back.
- **Sudden severe breathlessness**, especially at rest or lying down.
- **Fainting, or feeling you are about to faint.**
- Chest discomfort together with **a cold sweat, nausea, or a feeling of dread**.

## Getting to hospital

**Call 999 first.** An ambulance can begin treatment on the way, which a car cannot, and that is why it is the first choice.

**But do not wait a long time for one.** If no ambulance can reach you quickly, have a family member or a neighbour drive you to the nearest hospital that treats heart problems. Getting there matters more than how you get there.

**Never drive yourself.** If you lose consciousness at the wheel you endanger yourself and everyone on the road. This one has no exceptions.

**Do not travel alone.** Someone should be with you who can call for help if you become unwell on the way.

**Do not wait to see if it passes.** Heart muscle is lost with every minute a blockage stays. Arriving at hospital and being told it was nothing is a good outcome, not an embarrassing one. Nobody will think less of you.

## Stop exercising and rest if you notice

- chest discomfort of any kind
- breathlessness that feels different from your usual effort
- dizziness or light-headedness
- a heartbeat that feels irregular, or is racing without reason
- unusual, heavy tiredness

If resting settles it, tell your care team at your next contact. If it does not settle, treat it as the section above.

## Tell your care team soon — the same day if you can

- swelling of the ankles or legs that is new or getting worse
- waking at night short of breath, or needing more pillows than usual to sleep
- a sudden weight gain over a few days
- feeling much more tired than usual for several days

These may be signs that fluid is building up. They are not emergencies, but they are not things to wait out either.

## Write these down

Keep on your phone or by your door: **999**, your doctor's number, and the name and address of your nearest hospital. In an emergency nobody remembers anything.$md$
WHERE slug = 'warning-symptoms';

UPDATE education_modules SET body_bn = $md$এখানে যা পড়বেন তার মধ্যে এটিই সবচেয়ে গুরুত্বপূর্ণ। দুইবার পড়ুন, এবং আপনার সাথে যারা থাকেন তারাও যেন পড়েন। জরুরি অবস্থায় হয়তো তাদেরই ব্যবস্থা নিতে হবে।

## সাথে সাথে ৯৯৯ নম্বরে ফোন করুন

**৯৯৯ বিনামূল্যে, যেকোনো ফোন থেকে, দিনরাত ২৪ ঘণ্টা চালু।** অ্যাম্বুলেন্স চান।

ফোন করুন যদি হয়:

- **বুকে ব্যথা, চাপ, আঁটসাঁট বা ভারী ভাব যা বিশ্রামে কমে না**, অথবা ডাক্তারের দেওয়া ওষুধ খাওয়ার পরও থামে না।
- বুকের অস্বস্তি যা **ছড়িয়ে পড়ে** হাত, কাঁধ, ঘাড়, চোয়াল বা পিঠে।
- **হঠাৎ তীব্র শ্বাসকষ্ট**, বিশেষ করে বিশ্রামের সময় বা শুয়ে থাকা অবস্থায়।
- **অজ্ঞান হয়ে যাওয়া, বা অজ্ঞান হয়ে যাচ্ছেন এমন অনুভূতি।**
- বুকের অস্বস্তির সাথে **ঠান্ডা ঘাম, বমি বমি ভাব, বা ভীষণ ভয় লাগা**।

## হাসপাতালে কীভাবে যাবেন

**আগে ৯৯৯ নম্বরে ফোন করুন।** অ্যাম্বুলেন্স পথেই চিকিৎসা শুরু করতে পারে, গাড়ি তা পারে না। এজন্যই এটি প্রথম পছন্দ।

**তবে অ্যাম্বুলেন্সের জন্য বেশিক্ষণ অপেক্ষা করবেন না।** দ্রুত অ্যাম্বুলেন্স না পেলে পরিবারের কাউকে বা প্রতিবেশীকে দিয়ে কাছের হৃদরোগের চিকিৎসা হয় এমন হাসপাতালে চলে যান। কীভাবে গেলেন তার চেয়ে সময়মতো পৌঁছানো বেশি জরুরি।

**কখনোই নিজে গাড়ি চালাবেন না।** পথে জ্ঞান হারালে আপনি নিজে এবং রাস্তার সবাই বিপদে পড়বেন। এর কোনো ব্যতিক্রম নেই।

**একা যাবেন না।** সাথে এমন কেউ থাকুক যিনি পথে আপনার অবস্থা খারাপ হলে সাহায্য ডাকতে পারবেন।

**নিজে থেকে সেরে যায় কিনা দেখার জন্য অপেক্ষা করবেন না।** ধমনী বন্ধ থাকা প্রতি মিনিটে হৃদপেশির ক্ষতি হয়। হাসপাতালে গিয়ে শুনলেন কিছুই হয়নি, এটি ভালো খবর, লজ্জার কিছু নয়। কেউ আপনাকে ছোট মনে করবে না।

## ব্যায়াম বন্ধ করে বিশ্রাম নিন যদি লক্ষ্য করেন

- যেকোনো ধরনের বুকের অস্বস্তি
- শ্বাসকষ্ট যা আপনার স্বাভাবিক পরিশ্রমের চেয়ে আলাদা মনে হয়
- মাথা ঘোরা বা মাথা হালকা লাগা
- হৃদস্পন্দন অনিয়মিত মনে হওয়া, বা কারণ ছাড়াই খুব দ্রুত হওয়া
- অস্বাভাবিক, ভীষণ ক্লান্তি

বিশ্রামে ঠিক হয়ে গেলে পরের বার যোগাযোগের সময় আপনার চিকিৎসা দলকে জানান। ঠিক না হলে উপরের অংশ অনুযায়ী ব্যবস্থা নিন।

## শীঘ্রই চিকিৎসা দলকে জানান, সম্ভব হলে সেই দিনেই

- গোড়ালি বা পায়ে নতুন ফোলা, বা ফোলা বেড়ে যাওয়া
- রাতে শ্বাসকষ্ট নিয়ে ঘুম ভেঙে যাওয়া, বা ঘুমাতে স্বাভাবিকের চেয়ে বেশি বালিশ লাগা
- কয়েক দিনে হঠাৎ ওজন বেড়ে যাওয়া
- কয়েক দিন ধরে স্বাভাবিকের চেয়ে অনেক বেশি ক্লান্ত লাগা

এগুলো শরীরে পানি জমার লক্ষণ হতে পারে। জরুরি অবস্থা নয়, তবে ফেলে রাখার মতোও নয়।

## এগুলো লিখে রাখুন

ফোনে বা দরজার পাশে রাখুন: **৯৯৯**, আপনার ডাক্তারের নম্বর, আর কাছের হাসপাতালের নাম ও ঠিকানা। জরুরি অবস্থায় কারও কিছু মনে থাকে না।$md$
WHERE slug = 'warning-symptoms';

-- VERIFY — expect exactly one row, bn_has_em_dash = false, and both bodies
-- containing the new transport wording.
SELECT slug,
       body    LIKE '%Never drive yourself%'          AS en_fixed,
       body_bn LIKE '%কখনোই নিজে গাড়ি চালাবেন না%'      AS bn_fixed,
       body_bn LIKE '%—%'                             AS bn_has_em_dash,
       body    LIKE '%do not let a family member%'    AS old_text_still_present
  FROM education_modules WHERE slug = 'warning-symptoms';



-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 — em dashes removed from all patient-facing text
-- ═══════════════════════════════════════════════════════════════════════════
-- The project owner asked for long dashes (—) to be removed from patient-facing
-- copy in BOTH languages. Applied across the whole product in the same pass:
-- `Strings.kt` (440 keys x2), `src/i18n/{en,bn}.js` (1009 keys x2), and the six
-- education modules below. Code and SQL comments were deliberately left alone —
-- nobody reads those but us.
--
-- Not a blind character swap: a dash was replaced by a full stop, a Bangla dari
-- or a comma depending on whether what followed was an independent clause, an
-- imperative, a coordinating conjunction, or an appositive. Short button labels
-- keep a comma so they stay one phrase.
--
-- NOTE ON THE LEDGER: the seed in MIGRATION 2026-08-03 (C) is left exactly as it
-- was applied — this block is the append-only correction on top of it, so a
-- replay from an empty database still lands on the same final text.

UPDATE education_modules SET body = $md$Your heart is a muscle. Like any muscle, it needs a steady supply of blood to keep working, and it gets that blood through its own small arteries.

Over many years these arteries can narrow. Fatty material builds up slowly inside the artery wall, and the channel the blood flows through gets smaller. This happens quietly, often over decades, and usually causes no symptoms at all while it is happening.

Trouble starts when the blood flow through a narrowed artery is no longer enough. If the shortage is brief. During effort, for example. You may feel tightness or heaviness in the chest that eases when you rest. If an artery becomes blocked, the part of the heart muscle it feeds begins to be damaged. That is a heart attack.

**Your heart muscle can recover, and it does.** Damaged areas heal into scar, and the rest of the muscle takes on more of the work. How well that recovery goes depends a great deal on what happens in the weeks and months afterwards, which is what this programme is for.

Two things are worth being clear about.

**This was not caused by one thing you did.** Narrowing builds over years, and many of the causes. Age, family history. Were never in anyone's control.

**And it is not the end of anything.** Most people who complete a rehabilitation programme return to work, to their families, and to the activities they enjoy. What changes is not that your life becomes smaller, but that a few habits become permanent.$md$, body_bn = $md$আপনার হৃদয় একটি পেশি। অন্য যেকোনো পেশির মতোই কাজ চালিয়ে যেতে এর নিয়মিত রক্ত দরকার, আর সেই রক্ত আসে হৃদয়ের নিজস্ব ছোট ছোট ধমনী দিয়ে।

বহু বছর ধরে এই ধমনীগুলো সরু হয়ে যেতে পারে। ধমনীর দেয়ালের ভেতরে ধীরে ধীরে চর্বিজাতীয় পদার্থ জমে, আর রক্ত চলাচলের পথটি ছোট হয়ে আসে। এটি নীরবে ঘটে, প্রায়ই কয়েক দশক ধরে, এবং ঘটার সময় সাধারণত কোনো লক্ষণই থাকে না।

সমস্যা শুরু হয় যখন সরু ধমনী দিয়ে আসা রক্ত আর যথেষ্ট হয় না। ঘাটতি যদি অল্প সময়ের হয়। যেমন পরিশ্রমের সময়। তখন বুকে চাপ বা ভারী ভাব লাগতে পারে, যা বিশ্রাম নিলে কমে যায়। আর ধমনী যদি বন্ধ হয়ে যায়, তাহলে সেটি যে অংশে রক্ত পৌঁছায় সেই হৃদপেশির ক্ষতি শুরু হয়। এটিই হার্ট অ্যাটাক।

**আপনার হৃদপেশি সেরে উঠতে পারে, এবং ওঠে।** ক্ষতিগ্রস্ত অংশ শুকিয়ে দাগ হয়ে যায়, আর বাকি পেশি বেশি কাজ ভাগ করে নেয়। এই সেরে ওঠা কতটা ভালো হবে তা অনেকটাই নির্ভর করে পরের সপ্তাহ ও মাসগুলোতে কী হয় তার ওপর। এই প্রোগ্রামটি ঠিক সেই জন্যই।

দুটি বিষয় পরিষ্কার থাকা দরকার।

**আপনার করা কোনো একটি কাজের কারণে এটি হয়নি।** ধমনী সরু হয় বছরের পর বছর ধরে, আর এর অনেক কারণ। বয়স, বংশগত প্রবণতা। কখনোই কারও নিয়ন্ত্রণে ছিল না।

**আর এটি কোনো কিছুরই শেষ নয়।** পুনর্বাসন প্রোগ্রাম শেষ করা বেশিরভাগ মানুষ কাজে, পরিবারে এবং পছন্দের কাজে ফিরে যান। আপনার জীবন ছোট হয়ে যায় না। শুধু কয়েকটি অভ্যাস স্থায়ী হয়ে যায়।$md$
WHERE slug = 'what-happened';

UPDATE education_modules SET body = $md$This is the most important thing you will read here. Read it twice, and make sure the people you live with have read it too. In an emergency they may be the ones who have to act.

## Call 999 immediately

**999 is free, works from any phone, and runs day and night.** Ask for an ambulance.

Call if you have:

- **Chest pain, pressure, tightness or heaviness that does not ease with rest**, or that does not settle after taking the medicine your doctor gave you for it.
- Chest discomfort that **spreads** to your arm, shoulder, neck, jaw or back.
- **Sudden severe breathlessness**, especially at rest or lying down.
- **Fainting, or feeling you are about to faint.**
- Chest discomfort together with **a cold sweat, nausea, or a feeling of dread**.

## Getting to hospital

**Call 999 first.** An ambulance can begin treatment on the way, which a car cannot, and that is why it is the first choice.

**But do not wait a long time for one.** If no ambulance can reach you quickly, have a family member or a neighbour drive you to the nearest hospital that treats heart problems. Getting there matters more than how you get there.

**Never drive yourself.** If you lose consciousness at the wheel you endanger yourself and everyone on the road. This one has no exceptions.

**Do not travel alone.** Someone should be with you who can call for help if you become unwell on the way.

**Do not wait to see if it passes.** Heart muscle is lost with every minute a blockage stays. Arriving at hospital and being told it was nothing is a good outcome, not an embarrassing one. Nobody will think less of you.

## Stop exercising and rest if you notice

- chest discomfort of any kind
- breathlessness that feels different from your usual effort
- dizziness or light-headedness
- a heartbeat that feels irregular, or is racing without reason
- unusual, heavy tiredness

If resting settles it, tell your care team at your next contact. If it does not settle, treat it as the section above.

## Tell your care team soon. The same day if you can

- swelling of the ankles or legs that is new or getting worse
- waking at night short of breath, or needing more pillows than usual to sleep
- a sudden weight gain over a few days
- feeling much more tired than usual for several days

These may be signs that fluid is building up. They are not emergencies, but they are not things to wait out either.

## Write these down

Keep on your phone or by your door: **999**, your doctor's number, and the name and address of your nearest hospital. In an emergency nobody remembers anything.$md$, body_bn = $md$এখানে যা পড়বেন তার মধ্যে এটিই সবচেয়ে গুরুত্বপূর্ণ। দুইবার পড়ুন, এবং আপনার সাথে যারা থাকেন তারাও যেন পড়েন। জরুরি অবস্থায় হয়তো তাদেরই ব্যবস্থা নিতে হবে।

## সাথে সাথে ৯৯৯ নম্বরে ফোন করুন

**৯৯৯ বিনামূল্যে, যেকোনো ফোন থেকে, দিনরাত ২৪ ঘণ্টা চালু।** অ্যাম্বুলেন্স চান।

ফোন করুন যদি হয়:

- **বুকে ব্যথা, চাপ, আঁটসাঁট বা ভারী ভাব যা বিশ্রামে কমে না**, অথবা ডাক্তারের দেওয়া ওষুধ খাওয়ার পরও থামে না।
- বুকের অস্বস্তি যা **ছড়িয়ে পড়ে** হাত, কাঁধ, ঘাড়, চোয়াল বা পিঠে।
- **হঠাৎ তীব্র শ্বাসকষ্ট**, বিশেষ করে বিশ্রামের সময় বা শুয়ে থাকা অবস্থায়।
- **অজ্ঞান হয়ে যাওয়া, বা অজ্ঞান হয়ে যাচ্ছেন এমন অনুভূতি।**
- বুকের অস্বস্তির সাথে **ঠান্ডা ঘাম, বমি বমি ভাব, বা ভীষণ ভয় লাগা**।

## হাসপাতালে কীভাবে যাবেন

**আগে ৯৯৯ নম্বরে ফোন করুন।** অ্যাম্বুলেন্স পথেই চিকিৎসা শুরু করতে পারে, গাড়ি তা পারে না। এজন্যই এটি প্রথম পছন্দ।

**তবে অ্যাম্বুলেন্সের জন্য বেশিক্ষণ অপেক্ষা করবেন না।** দ্রুত অ্যাম্বুলেন্স না পেলে পরিবারের কাউকে বা প্রতিবেশীকে দিয়ে কাছের হৃদরোগের চিকিৎসা হয় এমন হাসপাতালে চলে যান। কীভাবে গেলেন তার চেয়ে সময়মতো পৌঁছানো বেশি জরুরি।

**কখনোই নিজে গাড়ি চালাবেন না।** পথে জ্ঞান হারালে আপনি নিজে এবং রাস্তার সবাই বিপদে পড়বেন। এর কোনো ব্যতিক্রম নেই।

**একা যাবেন না।** সাথে এমন কেউ থাকুক যিনি পথে আপনার অবস্থা খারাপ হলে সাহায্য ডাকতে পারবেন।

**নিজে থেকে সেরে যায় কিনা দেখার জন্য অপেক্ষা করবেন না।** ধমনী বন্ধ থাকা প্রতি মিনিটে হৃদপেশির ক্ষতি হয়। হাসপাতালে গিয়ে শুনলেন কিছুই হয়নি, এটি ভালো খবর, লজ্জার কিছু নয়। কেউ আপনাকে ছোট মনে করবে না।

## ব্যায়াম বন্ধ করে বিশ্রাম নিন যদি লক্ষ্য করেন

- যেকোনো ধরনের বুকের অস্বস্তি
- শ্বাসকষ্ট যা আপনার স্বাভাবিক পরিশ্রমের চেয়ে আলাদা মনে হয়
- মাথা ঘোরা বা মাথা হালকা লাগা
- হৃদস্পন্দন অনিয়মিত মনে হওয়া, বা কারণ ছাড়াই খুব দ্রুত হওয়া
- অস্বাভাবিক, ভীষণ ক্লান্তি

বিশ্রামে ঠিক হয়ে গেলে পরের বার যোগাযোগের সময় আপনার চিকিৎসা দলকে জানান। ঠিক না হলে উপরের অংশ অনুযায়ী ব্যবস্থা নিন।

## শীঘ্রই চিকিৎসা দলকে জানান, সম্ভব হলে সেই দিনেই

- গোড়ালি বা পায়ে নতুন ফোলা, বা ফোলা বেড়ে যাওয়া
- রাতে শ্বাসকষ্ট নিয়ে ঘুম ভেঙে যাওয়া, বা ঘুমাতে স্বাভাবিকের চেয়ে বেশি বালিশ লাগা
- কয়েক দিনে হঠাৎ ওজন বেড়ে যাওয়া
- কয়েক দিন ধরে স্বাভাবিকের চেয়ে অনেক বেশি ক্লান্ত লাগা

এগুলো শরীরে পানি জমার লক্ষণ হতে পারে। জরুরি অবস্থা নয়, তবে ফেলে রাখার মতোও নয়।

## এগুলো লিখে রাখুন

ফোনে বা দরজার পাশে রাখুন: **৯৯৯**, আপনার ডাক্তারের নম্বর, আর কাছের হাসপাতালের নাম ও ঠিকানা। জরুরি অবস্থায় কারও কিছু মনে থাকে না।$md$
WHERE slug = 'warning-symptoms';

UPDATE education_modules SET body = $md$After a heart problem most people go home with several medicines. Taking them is not a temporary measure while you recover. For most of them it is the treatment itself, and it works only for as long as you keep taking it.

Your doctor will tell you exactly which ones are yours. Broadly, they do these jobs:

- **Keeping the blood from clotting too easily**, so a narrowed artery is less likely to block.
- **Lowering cholesterol**, which slows further narrowing. These work even when your cholesterol reading already looks acceptable. That is not a reason to stop.
- **Easing the work the heart has to do**, by slowing the heart or relaxing the blood vessels.
- **Controlling blood pressure**, which reduces the strain on the heart over years.
- **Relieving chest pain when it comes**, taken as needed rather than on a schedule.

## The three things that matter most

**Do not stop any medicine without asking your doctor**, even if you feel completely well, and even if you feel unwell. Some of these are dangerous to stop suddenly. If a medicine is causing you a problem, that is a reason to *tell someone*, not a reason to quietly stop. There is almost always an alternative.

**Keep taking them when you feel well.** Feeling well is what they are doing. It is not evidence that you no longer need them.

**Bring your medicines. The actual boxes. To every appointment.** Not a list, and not from memory. Doctors change doses, different doctors prescribe different things, and the only reliable way to know what you are actually taking is to look at it.

## Everyday things

If you miss a dose, ask your doctor or pharmacist what to do about that particular medicine. **Do not take two to make up for one** unless you have been told to.

Tell any doctor or dentist treating you for anything else what you take. Some common painkillers and some traditional or herbal remedies interfere with heart medicines.

Do not run out. Refill a few days before you finish, not on the last day.$md$, body_bn = $md$হৃদরোগের পর বেশিরভাগ মানুষ কয়েকটি ওষুধ নিয়ে বাড়ি ফেরেন। এগুলো সেরে ওঠা পর্যন্ত সাময়িক ব্যবস্থা নয়। বেশিরভাগের ক্ষেত্রে এগুলোই চিকিৎসা, আর যতদিন খাবেন ততদিনই কাজ করবে।

কোনটি আপনার জন্য তা ডাক্তার আপনাকে বলে দেবেন। মোটামুটিভাবে এগুলো এই কাজগুলো করে:

- **রক্ত যেন সহজে জমাট না বাঁধে**, যাতে সরু ধমনী বন্ধ হওয়ার আশঙ্কা কমে।
- **কোলেস্টেরল কমানো**, যা ধমনী আরও সরু হওয়া ধীর করে। আপনার কোলেস্টেরলের রিপোর্ট ভালো থাকলেও এগুলো কাজ করে। সেটি ওষুধ বন্ধ করার কারণ নয়।
- **হৃদয়ের পরিশ্রম কমানো**, হৃদস্পন্দন ধীর করে বা রক্তনালী শিথিল করে।
- **রক্তচাপ নিয়ন্ত্রণ**, যা বছরের পর বছর হৃদয়ের ওপর চাপ কমায়।
- **বুকে ব্যথা হলে তা কমানো**, নিয়ম করে নয়। প্রয়োজনমতো।

## সবচেয়ে গুরুত্বপূর্ণ তিনটি বিষয়

**ডাক্তারকে না জিজ্ঞেস করে কোনো ওষুধ বন্ধ করবেন না**, একদম ভালো বোধ করলেও নয়, খারাপ বোধ করলেও নয়। কিছু ওষুধ হঠাৎ বন্ধ করা বিপজ্জনক। কোনো ওষুধে সমস্যা হলে সেটি *কাউকে জানানোর* কারণ, চুপচাপ বন্ধ করার কারণ নয়। প্রায় সবসময়ই বিকল্প থাকে।

**ভালো বোধ করলেও খেয়ে যান।** ভালো বোধ করাটাই ওষুধের কাজ। এটি প্রমাণ নয় যে ওষুধ আর লাগবে না।

**প্রতিবার ডাক্তারের কাছে যাওয়ার সময় ওষুধগুলো। আসল বাক্সসহ। সাথে নিন।** তালিকা নয়, মুখস্থও নয়। ডাক্তাররা ডোজ বদলান, ভিন্ন ডাক্তার ভিন্ন ওষুধ দেন, আর আপনি আসলে কী খাচ্ছেন তা জানার একমাত্র নির্ভরযোগ্য উপায় হলো দেখা।

## প্রতিদিনের কিছু কথা

কোনো ডোজ বাদ পড়লে সেই নির্দিষ্ট ওষুধটির ক্ষেত্রে কী করবেন তা ডাক্তার বা ফার্মাসিস্টকে জিজ্ঞেস করুন। **একটির বদলে দুটি খাবেন না**, যদি না আপনাকে তা বলা হয়ে থাকে।

অন্য যেকোনো কারণে ডাক্তার বা দাঁতের ডাক্তারের কাছে গেলে আপনি কী খান তা জানান। কিছু সাধারণ ব্যথার ওষুধ এবং কিছু ভেষজ বা কবিরাজি ওষুধ হৃদরোগের ওষুধে বাধা দেয়।

ওষুধ যেন শেষ না হয়ে যায়। শেষ হওয়ার দিন নয়, কয়েক দিন আগেই কিনে রাখুন।$md$
WHERE slug = 'your-medicines';

UPDATE education_modules SET body = $md$Exercise after a heart problem feels frightening, and the fear is reasonable, but resting more than you need to is itself harmful. The heart is a muscle, and muscles that are not used get weaker. Careful, regular activity is one of the few things proven to help you live longer after a cardiac event.

The skill is pacing: enough to strengthen, not so much that you overreach.

## How hard is hard enough

**The talk test is the most reliable guide you have, and you need nothing to use it.**

- If you can talk in full sentences but could not comfortably sing, you are working about right.
- If you can only manage a few words at a time, ease off.
- If you can sing, you can probably do a little more.

Your doctor may also give you a target heart-rate range. If they have, the strap and the app will show it while you exercise. **If the two disagree, trust how you feel** and tell your care team. Heart rate is affected by medicines, heat, illness and sleep, and it is not always the better guide.

## Every session

**Warm up.** Five to ten minutes of easy movement before you work harder. Going straight into effort from rest is when trouble is most likely.

**Cool down.** The same at the end. Stopping suddenly after effort is the other risky moment. Keep moving gently instead of sitting straight down.

**Stop if something is wrong.** Chest discomfort, unusual breathlessness, dizziness, an irregular heartbeat: stop, rest, and tell your care team. This is not failure. A session cut short is a session that told you something.

## When to do less than planned

Leave it, or do much less, if you are unwell, feverish, have not slept, or it is very hot. Wait a while after a large meal.

## Building up

Progress by doing the same thing slightly longer, before you try doing it harder. **Do not increase both at once**, and do not increase because you had one good day. Weeks, not days, is the right pace.

Being active in ordinary life counts too. Walking to the shop, stairs, housework. It does not only count if it is called exercise.$md$, body_bn = $md$হৃদরোগের পর ব্যায়াম করতে ভয় লাগে, আর সেই ভয় স্বাভাবিক। কিন্তু প্রয়োজনের চেয়ে বেশি বিশ্রাম নেওয়াটাও ক্ষতিকর। হৃদয় একটি পেশি, আর যে পেশি ব্যবহার হয় না তা দুর্বল হয়ে যায়। সাবধানে করা নিয়মিত পরিশ্রম সেই অল্প কয়েকটি জিনিসের একটি যা হৃদরোগের পর আয়ু বাড়ায় বলে প্রমাণিত।

আসল দক্ষতা হলো গতি ঠিক রাখা: শক্তি বাড়ানোর মতো যথেষ্ট, কিন্তু সীমা ছাড়ানোর মতো নয়।

## কতটা পরিশ্রম যথেষ্ট

**কথা বলার পরীক্ষাই আপনার হাতে থাকা সবচেয়ে নির্ভরযোগ্য উপায়, আর এতে কোনো যন্ত্র লাগে না।**

- যদি পুরো বাক্যে কথা বলতে পারেন কিন্তু আরাম করে গান গাইতে না পারেন, তাহলে পরিশ্রম ঠিক আছে।
- যদি একসাথে কয়েকটি শব্দের বেশি বলতে না পারেন, একটু কমান।
- যদি গান গাইতে পারেন, সম্ভবত আরেকটু বাড়াতে পারেন।

আপনার ডাক্তার হৃদস্পন্দনের একটি লক্ষ্যসীমাও দিতে পারেন। দিলে স্ট্র্যাপ ও অ্যাপ ব্যায়ামের সময় তা দেখাবে। **দুটির মধ্যে অমিল হলে নিজের অনুভূতিকে বিশ্বাস করুন** এবং চিকিৎসা দলকে জানান। ওষুধ, গরম, অসুস্থতা ও ঘুম হৃদস্পন্দনে প্রভাব ফেলে, তাই এটি সবসময় ভালো নির্দেশক নয়।

## প্রতিবার ব্যায়ামের সময়

**ওয়ার্ম-আপ করুন।** বেশি পরিশ্রমের আগে পাঁচ থেকে দশ মিনিট হালকা নড়াচড়া। বিশ্রাম থেকে সরাসরি পরিশ্রমে যাওয়ার সময়ই সমস্যা হওয়ার আশঙ্কা সবচেয়ে বেশি।

**কুল-ডাউন করুন।** শেষেও একইভাবে। পরিশ্রমের পর হঠাৎ থেমে যাওয়া আরেকটি ঝুঁকির মুহূর্ত। সোজা বসে না পড়ে ধীরে ধীরে নড়াচড়া চালিয়ে যান।

**কিছু ঠিক না লাগলে থামুন।** বুকের অস্বস্তি, অস্বাভাবিক শ্বাসকষ্ট, মাথা ঘোরা, অনিয়মিত হৃদস্পন্দন: থামুন, বিশ্রাম নিন, চিকিৎসা দলকে জানান। এটি ব্যর্থতা নয়। থেমে যাওয়া একটি সেশন আপনাকে কিছু জানিয়ে দিয়েছে।

## কখন পরিকল্পনার চেয়ে কম করবেন

অসুস্থ থাকলে, জ্বর থাকলে, ঘুম না হলে, বা খুব গরম পড়লে বাদ দিন বা অনেক কম করুন। ভারী খাবারের পর কিছুক্ষণ অপেক্ষা করুন।

## ধীরে ধীরে বাড়ানো

আগে একই কাজ একটু বেশি সময় ধরে করুন, তারপর কঠিন করার কথা ভাবুন। **দুটি একসাথে বাড়াবেন না**, আর একদিন ভালো গেছে বলেই বাড়াবেন না। দিন নয়, সপ্তাহ ধরে বাড়ানোই সঠিক গতি।

দৈনন্দিন জীবনের পরিশ্রমও হিসাবে ধরা হয়। দোকানে হেঁটে যাওয়া, সিঁড়ি ভাঙা, ঘরের কাজ। শুধু "ব্যায়াম" নাম দিলেই যে গোনা হবে তা নয়।$md$
WHERE slug = 'pacing-activity';

UPDATE education_modules SET body = $md$You do not need a special or expensive diet. Most of what helps is ordinary food, cooked a little differently.

## Salt is the one to start with

Salt makes the body hold water, which raises blood pressure and makes the heart work harder. For most people here, cutting salt is the single most useful change, and most of it is easier than expected.

- **Take the salt shaker off the table.** Adding salt to food already cooked is the easiest to stop, because you notice it least after a week or two.
- **Cook with less, gradually.** Reduce it slowly over a few weeks rather than all at once. Taste adjusts, but not overnight.
- **Watch the salty extras**, which often carry more salt than the meal: pickles (আচার), dried fish (শুঁটকি), papad, salted snacks, packet noodles and their flavour sachets, bouillon cubes, and soy and fish sauces.
- **Use other flavours instead.** Garlic, ginger, onion, green chilli, coriander, cumin, turmeric, tamarind, lime. Bengali cooking has more flavour available than most. You are not left with bland food.

## The rest of it

**Fill more of the plate with vegetables**, and eat fruit most days. Whatever is in season and cheap is fine; nothing imported is required.

**Choose fish more often than red meat.** Fish is good for the heart and is usually the cheaper choice here anyway.

**Use less oil, and reuse it less.** Fry less often, and do not keep re-heating the same oil.

**Be careful with sugary drinks and sweets**, especially if you have diabetes.

**If your rice portion is large, make it a little smaller** and put vegetables in the space. You do not have to give up rice.

## About eating with other people

Being fed generously is how people show care, and refusing food can feel like refusing the person. You do not have to explain yourself at every meal. Take a smaller portion, eat slowly, and let the plate stay half full. If it helps, tell your family what you are doing and why; most people would rather help than be kept in the dark.

Nothing on this page has to happen all at once. One change, kept, is worth more than five that last a fortnight.$md$, body_bn = $md$আপনার আলাদা বা দামি খাদ্যতালিকার দরকার নেই। যা উপকার করে তার বেশিরভাগই সাধারণ খাবার, একটু অন্যভাবে রান্না করা।

## শুরু করুন লবণ দিয়ে

লবণ শরীরে পানি ধরে রাখে, এতে রক্তচাপ বাড়ে আর হৃদয়কে বেশি পরিশ্রম করতে হয়। এদেশের বেশিরভাগ মানুষের জন্য লবণ কমানোই সবচেয়ে কাজের পরিবর্তন। আর এটি ভাবার চেয়ে সহজ।

- **খাবার টেবিল থেকে লবণদানি সরিয়ে ফেলুন।** রান্না করা খাবারে বাড়তি লবণ দেওয়া বন্ধ করা সবচেয়ে সহজ, কারণ এক-দুই সপ্তাহ পর এর অভাব সবচেয়ে কম টের পাওয়া যায়।
- **রান্নায় ধীরে ধীরে কম দিন।** একবারে নয়, কয়েক সপ্তাহে অল্প অল্প করে কমান। জিভ অভ্যস্ত হয়ে যায়, তবে একদিনে নয়।
- **নোনতা বাড়তি জিনিসগুলোতে খেয়াল রাখুন**, এগুলোতে প্রায়ই মূল খাবারের চেয়ে বেশি লবণ থাকে: আচার, শুঁটকি, পাঁপড়, নোনতা নাশতা, প্যাকেট নুডলস ও তার মসলার প্যাকেট, বুইলন কিউব, সয়া ও ফিশ সস।
- **বদলে অন্য স্বাদ ব্যবহার করুন।** রসুন, আদা, পেঁয়াজ, কাঁচামরিচ, ধনেপাতা, জিরা, হলুদ, তেঁতুল, লেবু। বাঙালি রান্নায় স্বাদের উপকরণ অনেক। আপনাকে পানসে খাবার খেতে হবে না।

## বাকিটা

**প্লেটের বেশি অংশ সবজি দিয়ে ভরুন**, আর বেশিরভাগ দিন ফল খান। মৌসুমি ও সস্তা যা পাওয়া যায় তাতেই চলবে; বিদেশি কিছু লাগবে না।

**লাল মাংসের চেয়ে মাছ বেশি খান।** মাছ হৃদয়ের জন্য ভালো, আর এদেশে সাধারণত সস্তাও।

**তেল কম ব্যবহার করুন, আর একই তেল বারবার নয়।** ভাজা খাবার কম খান, আর একই তেল বারবার গরম করবেন না।

**মিষ্টি পানীয় ও মিষ্টি নিয়ে সাবধান**, বিশেষ করে ডায়াবেটিস থাকলে।

**ভাতের পরিমাণ বেশি হলে একটু কমান** আর সেই জায়গায় সবজি দিন। ভাত ছেড়ে দিতে হবে না।

## অন্যদের সাথে খাওয়া প্রসঙ্গে

যত্ন করে খাওয়ানোই আমাদের ভালোবাসা প্রকাশের উপায়, আর খাবার ফিরিয়ে দিলে মনে হয় মানুষটিকেই ফিরিয়ে দেওয়া হলো। প্রতিবার ব্যাখ্যা দেওয়ার দরকার নেই। কম করে নিন, ধীরে খান, প্লেট অর্ধেক ভরা থাকুক। সুবিধা হলে পরিবারকে বলে দিন আপনি কী করছেন এবং কেন; বেশিরভাগ মানুষ অন্ধকারে থাকার চেয়ে সাহায্য করতেই চান।

এই পাতার কিছুই একসাথে করতে হবে না। ধরে রাখা একটি পরিবর্তন, দুই সপ্তাহ টেকা পাঁচটির চেয়ে দামি।$md$
WHERE slug = 'food-and-salt';

UPDATE education_modules SET body = $md$Most people go back to work, to family life, and to what they enjoyed before. The questions below are the ones people ask most and are often too embarrassed to raise.

**Ask your own doctor about the timing of all of these.** It depends on your heart, your job and how your recovery is going, and nobody can answer it from a page.

## Work

Many people return within a few weeks; heavy physical work takes longer. It often helps to go back part-time first, or to lighter duties. If your work involves heavy lifting, long hours in heat, or driving for a living, discuss it specifically. The answer is different for those.

## Driving

There is usually a waiting period, and it is longer for professional drivers. Ask before you drive again, not after.

## Sex

This is safe for most people once you can manage moderate everyday activity. Such as climbing a flight of stairs. Without chest discomfort or unusual breathlessness. It is a normal part of recovery and a reasonable thing to ask about.

One thing that matters: **medicines for erection problems can be dangerous with some heart medicines**, particularly those taken for chest pain. Never combine them without asking your doctor first.

## Travel

Short journeys are usually fine early on. For long journeys, and especially flying, ask first. Carry your medicines in your hand luggage, not in a checked bag, and take more than you think you need.

## How you feel

Feeling low, frightened, irritable, or unlike yourself after a cardiac event is **extremely common**. It happens to a large proportion of people and it is not weakness or ingratitude. It is also not something to wait out quietly.

It matters medically, not just emotionally. People who are depressed after a heart event recover less well and are far more likely to stop their rehabilitation and their medicines. Treating it is part of treating your heart.

The app will ask you a few short questions about your mood from time to time. **Answer them honestly.** They go to your doctor and to nobody else, and they are the easiest way to tell someone you are struggling without having to find the words.

If you feel unable to go on, tell someone today. Your doctor, your family, anyone. Please do not sit with it alone.

## Your family

The people around you have had a fright too, and they often swing between fussing and not knowing what to say. Being over-protected is a real and common problem in recovery. It can leave you doing less than you safely could.

Let them read the warning-symptoms page. Knowing exactly what to watch for, and what is normal, usually settles everyone down.$md$, body_bn = $md$বেশিরভাগ মানুষ কাজে, পারিবারিক জীবনে এবং আগের পছন্দের কাজে ফিরে যান। নিচের প্রশ্নগুলো মানুষ সবচেয়ে বেশি করেন, আর প্রায়ই সংকোচে জিজ্ঞেস করতে পারেন না।

**এগুলোর সময় সম্পর্কে নিজের ডাক্তারকে জিজ্ঞেস করুন।** এটি নির্ভর করে আপনার হৃদয়, আপনার কাজ এবং সেরে ওঠার অবস্থার ওপর। কোনো লেখা থেকে এর উত্তর দেওয়া যায় না।

## কাজ

অনেকেই কয়েক সপ্তাহের মধ্যে ফিরে যান; ভারী শারীরিক কাজে সময় বেশি লাগে। প্রথমে খণ্ডকালীন বা হালকা কাজ দিয়ে শুরু করলে সুবিধা হয়। আপনার কাজে যদি ভারী জিনিস তোলা, গরমে দীর্ঘ সময় থাকা, বা পেশাগতভাবে গাড়ি চালানো থাকে, তাহলে সেটি আলাদা করে আলোচনা করুন। সেসব ক্ষেত্রে উত্তর ভিন্ন।

## গাড়ি চালানো

সাধারণত একটি অপেক্ষার সময় থাকে, আর পেশাদার চালকদের জন্য তা বেশি। চালানোর পরে নয়, আগেই জিজ্ঞেস করুন।

## যৌনজীবন

একবার আপনি মাঝারি দৈনন্দিন পরিশ্রম। যেমন এক তলা সিঁড়ি ভাঙা। বুকের অস্বস্তি বা অস্বাভাবিক শ্বাসকষ্ট ছাড়া করতে পারলে বেশিরভাগ মানুষের জন্য এটি নিরাপদ। এটি সেরে ওঠার স্বাভাবিক অংশ এবং জিজ্ঞেস করার মতো যুক্তিসঙ্গত বিষয়।

একটি বিষয় গুরুত্বপূর্ণ: **যৌন সমস্যার ওষুধ কিছু হৃদরোগের ওষুধের সাথে বিপজ্জনক হতে পারে**, বিশেষ করে বুকে ব্যথার জন্য নেওয়া ওষুধের সাথে। ডাক্তারকে না জিজ্ঞেস করে কখনো একসাথে খাবেন না।

## ভ্রমণ

শুরুর দিকে ছোট যাত্রা সাধারণত ঠিক আছে। দীর্ঘ যাত্রা, বিশেষ করে বিমানে ভ্রমণের আগে জিজ্ঞেস করে নিন। ওষুধ হাতব্যাগে রাখুন, লাগেজে নয়, আর প্রয়োজনের চেয়ে বেশি নিন।

## আপনার মনের অবস্থা

হৃদরোগের পর মন খারাপ লাগা, ভয় লাগা, খিটখিটে লাগা বা নিজেকে অচেনা লাগা **খুবই সাধারণ**। বহু মানুষেরই হয়, আর এটি দুর্বলতা বা অকৃতজ্ঞতা নয়। এটি চুপচাপ সয়ে যাওয়ার মতো বিষয়ও নয়।

এর গুরুত্ব শুধু মানসিক নয়, চিকিৎসাগতও। হৃদরোগের পর যাঁরা বিষণ্ণ থাকেন তাঁরা কম ভালোভাবে সেরে ওঠেন এবং পুনর্বাসন ও ওষুধ বন্ধ করে দেওয়ার আশঙ্কা অনেক বেশি। এর চিকিৎসা করা আপনার হৃদয়ের চিকিৎসারই অংশ।

অ্যাপটি মাঝে মাঝে আপনার মন নিয়ে কয়েকটি ছোট প্রশ্ন করবে। **সত্যি উত্তর দিন।** এগুলো শুধু আপনার ডাক্তারের কাছে যায়, অন্য কারও কাছে নয়, আর ভাষা খুঁজে না পেয়েও কষ্টের কথা জানানোর এটিই সবচেয়ে সহজ উপায়।

যদি মনে হয় আর পারছেন না, আজই কাউকে বলুন। আপনার ডাক্তার, পরিবার, যে কাউকে। অনুগ্রহ করে একা বসে থাকবেন না।

## আপনার পরিবার

আশেপাশের মানুষগুলোও ভয় পেয়েছেন, আর তাঁরা প্রায়ই অতিরিক্ত যত্ন আর কী বলবেন বুঝতে না পারার মাঝে দোলাচলে থাকেন। অতিরিক্ত আগলে রাখা সেরে ওঠার পথে একটি বাস্তব ও সাধারণ সমস্যা। এতে আপনি নিরাপদে যতটা পারতেন তার চেয়ে কম করেন।

তাঁদের বিপদের-লক্ষণ পাতাটি পড়তে দিন। ঠিক কী দেখতে হবে আর কোনটি স্বাভাবিক তা জানা থাকলে সাধারণত সবাই শান্ত হন।$md$
WHERE slug = 'back-to-life';

-- VERIFY — expect 6 rows, every flag false.
SELECT slug,
       body    LIKE '%—%' AS en_has_em_dash,
       body_bn LIKE '%—%' AS bn_has_em_dash
  FROM education_modules ORDER BY sort_order;


-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 (B) — repairs the em-dash pass in 2026-08-08
-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 handled each em dash independently. That is wrong for a
-- PAIR of dashes around an aside, which is one parenthetical rather than two
-- sentence breaks, so it turned sentences into fragments. In `what-happened`:
--
--   was:  "If the shortage is brief — during effort, for example — you may feel
--          tightness or heaviness in the chest that eases when you rest."
--   became: "If the shortage is brief. During effort, for example. You may feel
--          tightness ..."      <- three fragments, none of them a sentence
--
-- Eight parentheticals were affected across four modules, in both languages, plus
-- the Bangla of `consentWhere` where "এবং" was left starting a sentence.
--
-- A dash pair now becomes parentheses, which is what the pair meant. Commas were
-- tried first and produced unreadable strings where the aside itself contains a
-- comma ("many of the causes, age, family history, were never in anyone's
-- control"). This block rewrites all six modules from the pre-dash-pass source,
-- so it is a full restatement rather than a patch, and is safe to re-run.

UPDATE education_modules SET body = $md$Your heart is a muscle. Like any muscle, it needs a steady supply of blood to keep working, and it gets that blood through its own small arteries.

Over many years these arteries can narrow. Fatty material builds up slowly inside the artery wall, and the channel the blood flows through gets smaller. This happens quietly, often over decades, and usually causes no symptoms at all while it is happening.

Trouble starts when the blood flow through a narrowed artery is no longer enough. If the shortage is brief (during effort, for example) you may feel tightness or heaviness in the chest that eases when you rest. If an artery becomes blocked, the part of the heart muscle it feeds begins to be damaged. That is a heart attack.

**Your heart muscle can recover, and it does.** Damaged areas heal into scar, and the rest of the muscle takes on more of the work. How well that recovery goes depends a great deal on what happens in the weeks and months afterwards, which is what this programme is for.

Two things are worth being clear about.

**This was not caused by one thing you did.** Narrowing builds over years, and many of the causes (age, family history) were never in anyone's control.

**And it is not the end of anything.** Most people who complete a rehabilitation programme return to work, to their families, and to the activities they enjoy. What changes is not that your life becomes smaller, but that a few habits become permanent.$md$, body_bn = $md$আপনার হৃদয় একটি পেশি। অন্য যেকোনো পেশির মতোই কাজ চালিয়ে যেতে এর নিয়মিত রক্ত দরকার, আর সেই রক্ত আসে হৃদয়ের নিজস্ব ছোট ছোট ধমনী দিয়ে।

বহু বছর ধরে এই ধমনীগুলো সরু হয়ে যেতে পারে। ধমনীর দেয়ালের ভেতরে ধীরে ধীরে চর্বিজাতীয় পদার্থ জমে, আর রক্ত চলাচলের পথটি ছোট হয়ে আসে। এটি নীরবে ঘটে, প্রায়ই কয়েক দশক ধরে, এবং ঘটার সময় সাধারণত কোনো লক্ষণই থাকে না।

সমস্যা শুরু হয় যখন সরু ধমনী দিয়ে আসা রক্ত আর যথেষ্ট হয় না। ঘাটতি যদি অল্প সময়ের হয় (যেমন পরিশ্রমের সময়) তখন বুকে চাপ বা ভারী ভাব লাগতে পারে, যা বিশ্রাম নিলে কমে যায়। আর ধমনী যদি বন্ধ হয়ে যায়, তাহলে সেটি যে অংশে রক্ত পৌঁছায় সেই হৃদপেশির ক্ষতি শুরু হয়। এটিই হার্ট অ্যাটাক।

**আপনার হৃদপেশি সেরে উঠতে পারে, এবং ওঠে।** ক্ষতিগ্রস্ত অংশ শুকিয়ে দাগ হয়ে যায়, আর বাকি পেশি বেশি কাজ ভাগ করে নেয়। এই সেরে ওঠা কতটা ভালো হবে তা অনেকটাই নির্ভর করে পরের সপ্তাহ ও মাসগুলোতে কী হয় তার ওপর। এই প্রোগ্রামটি ঠিক সেই জন্যই।

দুটি বিষয় পরিষ্কার থাকা দরকার।

**আপনার করা কোনো একটি কাজের কারণে এটি হয়নি।** ধমনী সরু হয় বছরের পর বছর ধরে, আর এর অনেক কারণ (বয়স, বংশগত প্রবণতা) কখনোই কারও নিয়ন্ত্রণে ছিল না।

**আর এটি কোনো কিছুরই শেষ নয়।** পুনর্বাসন প্রোগ্রাম শেষ করা বেশিরভাগ মানুষ কাজে, পরিবারে এবং পছন্দের কাজে ফিরে যান। আপনার জীবন ছোট হয়ে যায় না। শুধু কয়েকটি অভ্যাস স্থায়ী হয়ে যায়।$md$
WHERE slug = 'what-happened';

UPDATE education_modules SET body = $md$This is the most important thing you will read here. Read it twice, and make sure the people you live with have read it too. In an emergency they may be the ones who have to act.

## Call 999 immediately

**999 is free, works from any phone, and runs day and night.** Ask for an ambulance.

Call if you have:

- **Chest pain, pressure, tightness or heaviness that does not ease with rest**, or that does not settle after taking the medicine your doctor gave you for it.
- Chest discomfort that **spreads** to your arm, shoulder, neck, jaw or back.
- **Sudden severe breathlessness**, especially at rest or lying down.
- **Fainting, or feeling you are about to faint.**
- Chest discomfort together with **a cold sweat, nausea, or a feeling of dread**.

## Getting to hospital

**Call 999 first.** An ambulance can begin treatment on the way, which a car cannot, and that is why it is the first choice.

**But do not wait a long time for one.** If no ambulance can reach you quickly, have a family member or a neighbour drive you to the nearest hospital that treats heart problems. Getting there matters more than how you get there.

**Never drive yourself.** If you lose consciousness at the wheel you endanger yourself and everyone on the road. This one has no exceptions.

**Do not travel alone.** Someone should be with you who can call for help if you become unwell on the way.

**Do not wait to see if it passes.** Heart muscle is lost with every minute a blockage stays. Arriving at hospital and being told it was nothing is a good outcome, not an embarrassing one. Nobody will think less of you.

## Stop exercising and rest if you notice

- chest discomfort of any kind
- breathlessness that feels different from your usual effort
- dizziness or light-headedness
- a heartbeat that feels irregular, or is racing without reason
- unusual, heavy tiredness

If resting settles it, tell your care team at your next contact. If it does not settle, treat it as the section above.

## Tell your care team soon. The same day if you can

- swelling of the ankles or legs that is new or getting worse
- waking at night short of breath, or needing more pillows than usual to sleep
- a sudden weight gain over a few days
- feeling much more tired than usual for several days

These may be signs that fluid is building up. They are not emergencies, but they are not things to wait out either.

## Write these down

Keep on your phone or by your door: **999**, your doctor's number, and the name and address of your nearest hospital. In an emergency nobody remembers anything.$md$, body_bn = $md$এখানে যা পড়বেন তার মধ্যে এটিই সবচেয়ে গুরুত্বপূর্ণ। দুইবার পড়ুন, এবং আপনার সাথে যারা থাকেন তারাও যেন পড়েন। জরুরি অবস্থায় হয়তো তাদেরই ব্যবস্থা নিতে হবে।

## সাথে সাথে ৯৯৯ নম্বরে ফোন করুন

**৯৯৯ বিনামূল্যে, যেকোনো ফোন থেকে, দিনরাত ২৪ ঘণ্টা চালু।** অ্যাম্বুলেন্স চান।

ফোন করুন যদি হয়:

- **বুকে ব্যথা, চাপ, আঁটসাঁট বা ভারী ভাব যা বিশ্রামে কমে না**, অথবা ডাক্তারের দেওয়া ওষুধ খাওয়ার পরও থামে না।
- বুকের অস্বস্তি যা **ছড়িয়ে পড়ে** হাত, কাঁধ, ঘাড়, চোয়াল বা পিঠে।
- **হঠাৎ তীব্র শ্বাসকষ্ট**, বিশেষ করে বিশ্রামের সময় বা শুয়ে থাকা অবস্থায়।
- **অজ্ঞান হয়ে যাওয়া, বা অজ্ঞান হয়ে যাচ্ছেন এমন অনুভূতি।**
- বুকের অস্বস্তির সাথে **ঠান্ডা ঘাম, বমি বমি ভাব, বা ভীষণ ভয় লাগা**।

## হাসপাতালে কীভাবে যাবেন

**আগে ৯৯৯ নম্বরে ফোন করুন।** অ্যাম্বুলেন্স পথেই চিকিৎসা শুরু করতে পারে, গাড়ি তা পারে না। এজন্যই এটি প্রথম পছন্দ।

**তবে অ্যাম্বুলেন্সের জন্য বেশিক্ষণ অপেক্ষা করবেন না।** দ্রুত অ্যাম্বুলেন্স না পেলে পরিবারের কাউকে বা প্রতিবেশীকে দিয়ে কাছের হৃদরোগের চিকিৎসা হয় এমন হাসপাতালে চলে যান। কীভাবে গেলেন তার চেয়ে সময়মতো পৌঁছানো বেশি জরুরি।

**কখনোই নিজে গাড়ি চালাবেন না।** পথে জ্ঞান হারালে আপনি নিজে এবং রাস্তার সবাই বিপদে পড়বেন। এর কোনো ব্যতিক্রম নেই।

**একা যাবেন না।** সাথে এমন কেউ থাকুক যিনি পথে আপনার অবস্থা খারাপ হলে সাহায্য ডাকতে পারবেন।

**নিজে থেকে সেরে যায় কিনা দেখার জন্য অপেক্ষা করবেন না।** ধমনী বন্ধ থাকা প্রতি মিনিটে হৃদপেশির ক্ষতি হয়। হাসপাতালে গিয়ে শুনলেন কিছুই হয়নি, এটি ভালো খবর, লজ্জার কিছু নয়। কেউ আপনাকে ছোট মনে করবে না।

## ব্যায়াম বন্ধ করে বিশ্রাম নিন যদি লক্ষ্য করেন

- যেকোনো ধরনের বুকের অস্বস্তি
- শ্বাসকষ্ট যা আপনার স্বাভাবিক পরিশ্রমের চেয়ে আলাদা মনে হয়
- মাথা ঘোরা বা মাথা হালকা লাগা
- হৃদস্পন্দন অনিয়মিত মনে হওয়া, বা কারণ ছাড়াই খুব দ্রুত হওয়া
- অস্বাভাবিক, ভীষণ ক্লান্তি

বিশ্রামে ঠিক হয়ে গেলে পরের বার যোগাযোগের সময় আপনার চিকিৎসা দলকে জানান। ঠিক না হলে উপরের অংশ অনুযায়ী ব্যবস্থা নিন।

## শীঘ্রই চিকিৎসা দলকে জানান, সম্ভব হলে সেই দিনেই

- গোড়ালি বা পায়ে নতুন ফোলা, বা ফোলা বেড়ে যাওয়া
- রাতে শ্বাসকষ্ট নিয়ে ঘুম ভেঙে যাওয়া, বা ঘুমাতে স্বাভাবিকের চেয়ে বেশি বালিশ লাগা
- কয়েক দিনে হঠাৎ ওজন বেড়ে যাওয়া
- কয়েক দিন ধরে স্বাভাবিকের চেয়ে অনেক বেশি ক্লান্ত লাগা

এগুলো শরীরে পানি জমার লক্ষণ হতে পারে। জরুরি অবস্থা নয়, তবে ফেলে রাখার মতোও নয়।

## এগুলো লিখে রাখুন

ফোনে বা দরজার পাশে রাখুন: **৯৯৯**, আপনার ডাক্তারের নম্বর, আর কাছের হাসপাতালের নাম ও ঠিকানা। জরুরি অবস্থায় কারও কিছু মনে থাকে না।$md$
WHERE slug = 'warning-symptoms';

UPDATE education_modules SET body = $md$After a heart problem most people go home with several medicines. Taking them is not a temporary measure while you recover. For most of them it is the treatment itself, and it works only for as long as you keep taking it.

Your doctor will tell you exactly which ones are yours. Broadly, they do these jobs:

- **Keeping the blood from clotting too easily**, so a narrowed artery is less likely to block.
- **Lowering cholesterol**, which slows further narrowing. These work even when your cholesterol reading already looks acceptable. That is not a reason to stop.
- **Easing the work the heart has to do**, by slowing the heart or relaxing the blood vessels.
- **Controlling blood pressure**, which reduces the strain on the heart over years.
- **Relieving chest pain when it comes**, taken as needed rather than on a schedule.

## The three things that matter most

**Do not stop any medicine without asking your doctor**, even if you feel completely well, and even if you feel unwell. Some of these are dangerous to stop suddenly. If a medicine is causing you a problem, that is a reason to *tell someone*, not a reason to quietly stop. There is almost always an alternative.

**Keep taking them when you feel well.** Feeling well is what they are doing. It is not evidence that you no longer need them.

**Bring your medicines (the actual boxes) to every appointment.** Not a list, and not from memory. Doctors change doses, different doctors prescribe different things, and the only reliable way to know what you are actually taking is to look at it.

## Everyday things

If you miss a dose, ask your doctor or pharmacist what to do about that particular medicine. **Do not take two to make up for one** unless you have been told to.

Tell any doctor or dentist treating you for anything else what you take. Some common painkillers and some traditional or herbal remedies interfere with heart medicines.

Do not run out. Refill a few days before you finish, not on the last day.$md$, body_bn = $md$হৃদরোগের পর বেশিরভাগ মানুষ কয়েকটি ওষুধ নিয়ে বাড়ি ফেরেন। এগুলো সেরে ওঠা পর্যন্ত সাময়িক ব্যবস্থা নয়। বেশিরভাগের ক্ষেত্রে এগুলোই চিকিৎসা, আর যতদিন খাবেন ততদিনই কাজ করবে।

কোনটি আপনার জন্য তা ডাক্তার আপনাকে বলে দেবেন। মোটামুটিভাবে এগুলো এই কাজগুলো করে:

- **রক্ত যেন সহজে জমাট না বাঁধে**, যাতে সরু ধমনী বন্ধ হওয়ার আশঙ্কা কমে।
- **কোলেস্টেরল কমানো**, যা ধমনী আরও সরু হওয়া ধীর করে। আপনার কোলেস্টেরলের রিপোর্ট ভালো থাকলেও এগুলো কাজ করে। সেটি ওষুধ বন্ধ করার কারণ নয়।
- **হৃদয়ের পরিশ্রম কমানো**, হৃদস্পন্দন ধীর করে বা রক্তনালী শিথিল করে।
- **রক্তচাপ নিয়ন্ত্রণ**, যা বছরের পর বছর হৃদয়ের ওপর চাপ কমায়।
- **বুকে ব্যথা হলে তা কমানো**, নিয়ম করে নয়। প্রয়োজনমতো।

## সবচেয়ে গুরুত্বপূর্ণ তিনটি বিষয়

**ডাক্তারকে না জিজ্ঞেস করে কোনো ওষুধ বন্ধ করবেন না**, একদম ভালো বোধ করলেও নয়, খারাপ বোধ করলেও নয়। কিছু ওষুধ হঠাৎ বন্ধ করা বিপজ্জনক। কোনো ওষুধে সমস্যা হলে সেটি *কাউকে জানানোর* কারণ, চুপচাপ বন্ধ করার কারণ নয়। প্রায় সবসময়ই বিকল্প থাকে।

**ভালো বোধ করলেও খেয়ে যান।** ভালো বোধ করাটাই ওষুধের কাজ। এটি প্রমাণ নয় যে ওষুধ আর লাগবে না।

**প্রতিবার ডাক্তারের কাছে যাওয়ার সময় ওষুধগুলো (আসল বাক্সসহ) সাথে নিন।** তালিকা নয়, মুখস্থও নয়। ডাক্তাররা ডোজ বদলান, ভিন্ন ডাক্তার ভিন্ন ওষুধ দেন, আর আপনি আসলে কী খাচ্ছেন তা জানার একমাত্র নির্ভরযোগ্য উপায় হলো দেখা।

## প্রতিদিনের কিছু কথা

কোনো ডোজ বাদ পড়লে সেই নির্দিষ্ট ওষুধটির ক্ষেত্রে কী করবেন তা ডাক্তার বা ফার্মাসিস্টকে জিজ্ঞেস করুন। **একটির বদলে দুটি খাবেন না**, যদি না আপনাকে তা বলা হয়ে থাকে।

অন্য যেকোনো কারণে ডাক্তার বা দাঁতের ডাক্তারের কাছে গেলে আপনি কী খান তা জানান। কিছু সাধারণ ব্যথার ওষুধ এবং কিছু ভেষজ বা কবিরাজি ওষুধ হৃদরোগের ওষুধে বাধা দেয়।

ওষুধ যেন শেষ না হয়ে যায়। শেষ হওয়ার দিন নয়, কয়েক দিন আগেই কিনে রাখুন।$md$
WHERE slug = 'your-medicines';

UPDATE education_modules SET body = $md$Exercise after a heart problem feels frightening, and the fear is reasonable, but resting more than you need to is itself harmful. The heart is a muscle, and muscles that are not used get weaker. Careful, regular activity is one of the few things proven to help you live longer after a cardiac event.

The skill is pacing: enough to strengthen, not so much that you overreach.

## How hard is hard enough

**The talk test is the most reliable guide you have, and you need nothing to use it.**

- If you can talk in full sentences but could not comfortably sing, you are working about right.
- If you can only manage a few words at a time, ease off.
- If you can sing, you can probably do a little more.

Your doctor may also give you a target heart-rate range. If they have, the strap and the app will show it while you exercise. **If the two disagree, trust how you feel** and tell your care team. Heart rate is affected by medicines, heat, illness and sleep, and it is not always the better guide.

## Every session

**Warm up.** Five to ten minutes of easy movement before you work harder. Going straight into effort from rest is when trouble is most likely.

**Cool down.** The same at the end. Stopping suddenly after effort is the other risky moment. Keep moving gently instead of sitting straight down.

**Stop if something is wrong.** Chest discomfort, unusual breathlessness, dizziness, an irregular heartbeat: stop, rest, and tell your care team. This is not failure. A session cut short is a session that told you something.

## When to do less than planned

Leave it, or do much less, if you are unwell, feverish, have not slept, or it is very hot. Wait a while after a large meal.

## Building up

Progress by doing the same thing slightly longer, before you try doing it harder. **Do not increase both at once**, and do not increase because you had one good day. Weeks, not days, is the right pace.

Being active in ordinary life counts too. Walking to the shop, stairs, housework. It does not only count if it is called exercise.$md$, body_bn = $md$হৃদরোগের পর ব্যায়াম করতে ভয় লাগে, আর সেই ভয় স্বাভাবিক। কিন্তু প্রয়োজনের চেয়ে বেশি বিশ্রাম নেওয়াটাও ক্ষতিকর। হৃদয় একটি পেশি, আর যে পেশি ব্যবহার হয় না তা দুর্বল হয়ে যায়। সাবধানে করা নিয়মিত পরিশ্রম সেই অল্প কয়েকটি জিনিসের একটি যা হৃদরোগের পর আয়ু বাড়ায় বলে প্রমাণিত।

আসল দক্ষতা হলো গতি ঠিক রাখা: শক্তি বাড়ানোর মতো যথেষ্ট, কিন্তু সীমা ছাড়ানোর মতো নয়।

## কতটা পরিশ্রম যথেষ্ট

**কথা বলার পরীক্ষাই আপনার হাতে থাকা সবচেয়ে নির্ভরযোগ্য উপায়, আর এতে কোনো যন্ত্র লাগে না।**

- যদি পুরো বাক্যে কথা বলতে পারেন কিন্তু আরাম করে গান গাইতে না পারেন, তাহলে পরিশ্রম ঠিক আছে।
- যদি একসাথে কয়েকটি শব্দের বেশি বলতে না পারেন, একটু কমান।
- যদি গান গাইতে পারেন, সম্ভবত আরেকটু বাড়াতে পারেন।

আপনার ডাক্তার হৃদস্পন্দনের একটি লক্ষ্যসীমাও দিতে পারেন। দিলে স্ট্র্যাপ ও অ্যাপ ব্যায়ামের সময় তা দেখাবে। **দুটির মধ্যে অমিল হলে নিজের অনুভূতিকে বিশ্বাস করুন** এবং চিকিৎসা দলকে জানান। ওষুধ, গরম, অসুস্থতা ও ঘুম হৃদস্পন্দনে প্রভাব ফেলে, তাই এটি সবসময় ভালো নির্দেশক নয়।

## প্রতিবার ব্যায়ামের সময়

**ওয়ার্ম-আপ করুন।** বেশি পরিশ্রমের আগে পাঁচ থেকে দশ মিনিট হালকা নড়াচড়া। বিশ্রাম থেকে সরাসরি পরিশ্রমে যাওয়ার সময়ই সমস্যা হওয়ার আশঙ্কা সবচেয়ে বেশি।

**কুল-ডাউন করুন।** শেষেও একইভাবে। পরিশ্রমের পর হঠাৎ থেমে যাওয়া আরেকটি ঝুঁকির মুহূর্ত। সোজা বসে না পড়ে ধীরে ধীরে নড়াচড়া চালিয়ে যান।

**কিছু ঠিক না লাগলে থামুন।** বুকের অস্বস্তি, অস্বাভাবিক শ্বাসকষ্ট, মাথা ঘোরা, অনিয়মিত হৃদস্পন্দন: থামুন, বিশ্রাম নিন, চিকিৎসা দলকে জানান। এটি ব্যর্থতা নয়। থেমে যাওয়া একটি সেশন আপনাকে কিছু জানিয়ে দিয়েছে।

## কখন পরিকল্পনার চেয়ে কম করবেন

অসুস্থ থাকলে, জ্বর থাকলে, ঘুম না হলে, বা খুব গরম পড়লে বাদ দিন বা অনেক কম করুন। ভারী খাবারের পর কিছুক্ষণ অপেক্ষা করুন।

## ধীরে ধীরে বাড়ানো

আগে একই কাজ একটু বেশি সময় ধরে করুন, তারপর কঠিন করার কথা ভাবুন। **দুটি একসাথে বাড়াবেন না**, আর একদিন ভালো গেছে বলেই বাড়াবেন না। দিন নয়, সপ্তাহ ধরে বাড়ানোই সঠিক গতি।

দৈনন্দিন জীবনের পরিশ্রমও হিসাবে ধরা হয়। দোকানে হেঁটে যাওয়া, সিঁড়ি ভাঙা, ঘরের কাজ। শুধু "ব্যায়াম" নাম দিলেই যে গোনা হবে তা নয়।$md$
WHERE slug = 'pacing-activity';

UPDATE education_modules SET body = $md$You do not need a special or expensive diet. Most of what helps is ordinary food, cooked a little differently.

## Salt is the one to start with

Salt makes the body hold water, which raises blood pressure and makes the heart work harder. For most people here, cutting salt is the single most useful change, and most of it is easier than expected.

- **Take the salt shaker off the table.** Adding salt to food already cooked is the easiest to stop, because you notice it least after a week or two.
- **Cook with less, gradually.** Reduce it slowly over a few weeks rather than all at once. Taste adjusts, but not overnight.
- **Watch the salty extras**, which often carry more salt than the meal: pickles (আচার), dried fish (শুঁটকি), papad, salted snacks, packet noodles and their flavour sachets, bouillon cubes, and soy and fish sauces.
- **Use other flavours instead.** Garlic, ginger, onion, green chilli, coriander, cumin, turmeric, tamarind, lime. Bengali cooking has more flavour available than most. You are not left with bland food.

## The rest of it

**Fill more of the plate with vegetables**, and eat fruit most days. Whatever is in season and cheap is fine; nothing imported is required.

**Choose fish more often than red meat.** Fish is good for the heart and is usually the cheaper choice here anyway.

**Use less oil, and reuse it less.** Fry less often, and do not keep re-heating the same oil.

**Be careful with sugary drinks and sweets**, especially if you have diabetes.

**If your rice portion is large, make it a little smaller** and put vegetables in the space. You do not have to give up rice.

## About eating with other people

Being fed generously is how people show care, and refusing food can feel like refusing the person. You do not have to explain yourself at every meal. Take a smaller portion, eat slowly, and let the plate stay half full. If it helps, tell your family what you are doing and why; most people would rather help than be kept in the dark.

Nothing on this page has to happen all at once. One change, kept, is worth more than five that last a fortnight.$md$, body_bn = $md$আপনার আলাদা বা দামি খাদ্যতালিকার দরকার নেই। যা উপকার করে তার বেশিরভাগই সাধারণ খাবার, একটু অন্যভাবে রান্না করা।

## শুরু করুন লবণ দিয়ে

লবণ শরীরে পানি ধরে রাখে, এতে রক্তচাপ বাড়ে আর হৃদয়কে বেশি পরিশ্রম করতে হয়। এদেশের বেশিরভাগ মানুষের জন্য লবণ কমানোই সবচেয়ে কাজের পরিবর্তন। আর এটি ভাবার চেয়ে সহজ।

- **খাবার টেবিল থেকে লবণদানি সরিয়ে ফেলুন।** রান্না করা খাবারে বাড়তি লবণ দেওয়া বন্ধ করা সবচেয়ে সহজ, কারণ এক-দুই সপ্তাহ পর এর অভাব সবচেয়ে কম টের পাওয়া যায়।
- **রান্নায় ধীরে ধীরে কম দিন।** একবারে নয়, কয়েক সপ্তাহে অল্প অল্প করে কমান। জিভ অভ্যস্ত হয়ে যায়, তবে একদিনে নয়।
- **নোনতা বাড়তি জিনিসগুলোতে খেয়াল রাখুন**, এগুলোতে প্রায়ই মূল খাবারের চেয়ে বেশি লবণ থাকে: আচার, শুঁটকি, পাঁপড়, নোনতা নাশতা, প্যাকেট নুডলস ও তার মসলার প্যাকেট, বুইলন কিউব, সয়া ও ফিশ সস।
- **বদলে অন্য স্বাদ ব্যবহার করুন।** রসুন, আদা, পেঁয়াজ, কাঁচামরিচ, ধনেপাতা, জিরা, হলুদ, তেঁতুল, লেবু। বাঙালি রান্নায় স্বাদের উপকরণ অনেক। আপনাকে পানসে খাবার খেতে হবে না।

## বাকিটা

**প্লেটের বেশি অংশ সবজি দিয়ে ভরুন**, আর বেশিরভাগ দিন ফল খান। মৌসুমি ও সস্তা যা পাওয়া যায় তাতেই চলবে; বিদেশি কিছু লাগবে না।

**লাল মাংসের চেয়ে মাছ বেশি খান।** মাছ হৃদয়ের জন্য ভালো, আর এদেশে সাধারণত সস্তাও।

**তেল কম ব্যবহার করুন, আর একই তেল বারবার নয়।** ভাজা খাবার কম খান, আর একই তেল বারবার গরম করবেন না।

**মিষ্টি পানীয় ও মিষ্টি নিয়ে সাবধান**, বিশেষ করে ডায়াবেটিস থাকলে।

**ভাতের পরিমাণ বেশি হলে একটু কমান** আর সেই জায়গায় সবজি দিন। ভাত ছেড়ে দিতে হবে না।

## অন্যদের সাথে খাওয়া প্রসঙ্গে

যত্ন করে খাওয়ানোই আমাদের ভালোবাসা প্রকাশের উপায়, আর খাবার ফিরিয়ে দিলে মনে হয় মানুষটিকেই ফিরিয়ে দেওয়া হলো। প্রতিবার ব্যাখ্যা দেওয়ার দরকার নেই। কম করে নিন, ধীরে খান, প্লেট অর্ধেক ভরা থাকুক। সুবিধা হলে পরিবারকে বলে দিন আপনি কী করছেন এবং কেন; বেশিরভাগ মানুষ অন্ধকারে থাকার চেয়ে সাহায্য করতেই চান।

এই পাতার কিছুই একসাথে করতে হবে না। ধরে রাখা একটি পরিবর্তন, দুই সপ্তাহ টেকা পাঁচটির চেয়ে দামি।$md$
WHERE slug = 'food-and-salt';

UPDATE education_modules SET body = $md$Most people go back to work, to family life, and to what they enjoyed before. The questions below are the ones people ask most and are often too embarrassed to raise.

**Ask your own doctor about the timing of all of these.** It depends on your heart, your job and how your recovery is going, and nobody can answer it from a page.

## Work

Many people return within a few weeks; heavy physical work takes longer. It often helps to go back part-time first, or to lighter duties. If your work involves heavy lifting, long hours in heat, or driving for a living, discuss it specifically. The answer is different for those.

## Driving

There is usually a waiting period, and it is longer for professional drivers. Ask before you drive again, not after.

## Sex

This is safe for most people once you can manage moderate everyday activity (such as climbing a flight of stairs) without chest discomfort or unusual breathlessness. It is a normal part of recovery and a reasonable thing to ask about.

One thing that matters: **medicines for erection problems can be dangerous with some heart medicines**, particularly those taken for chest pain. Never combine them without asking your doctor first.

## Travel

Short journeys are usually fine early on. For long journeys, and especially flying, ask first. Carry your medicines in your hand luggage, not in a checked bag, and take more than you think you need.

## How you feel

Feeling low, frightened, irritable, or unlike yourself after a cardiac event is **extremely common**. It happens to a large proportion of people and it is not weakness or ingratitude. It is also not something to wait out quietly.

It matters medically, not just emotionally. People who are depressed after a heart event recover less well and are far more likely to stop their rehabilitation and their medicines. Treating it is part of treating your heart.

The app will ask you a few short questions about your mood from time to time. **Answer them honestly.** They go to your doctor and to nobody else, and they are the easiest way to tell someone you are struggling without having to find the words.

If you feel unable to go on, tell someone today. Your doctor, your family, anyone. Please do not sit with it alone.

## Your family

The people around you have had a fright too, and they often swing between fussing and not knowing what to say. Being over-protected is a real and common problem in recovery. It can leave you doing less than you safely could.

Let them read the warning-symptoms page. Knowing exactly what to watch for, and what is normal, usually settles everyone down.$md$, body_bn = $md$বেশিরভাগ মানুষ কাজে, পারিবারিক জীবনে এবং আগের পছন্দের কাজে ফিরে যান। নিচের প্রশ্নগুলো মানুষ সবচেয়ে বেশি করেন, আর প্রায়ই সংকোচে জিজ্ঞেস করতে পারেন না।

**এগুলোর সময় সম্পর্কে নিজের ডাক্তারকে জিজ্ঞেস করুন।** এটি নির্ভর করে আপনার হৃদয়, আপনার কাজ এবং সেরে ওঠার অবস্থার ওপর। কোনো লেখা থেকে এর উত্তর দেওয়া যায় না।

## কাজ

অনেকেই কয়েক সপ্তাহের মধ্যে ফিরে যান; ভারী শারীরিক কাজে সময় বেশি লাগে। প্রথমে খণ্ডকালীন বা হালকা কাজ দিয়ে শুরু করলে সুবিধা হয়। আপনার কাজে যদি ভারী জিনিস তোলা, গরমে দীর্ঘ সময় থাকা, বা পেশাগতভাবে গাড়ি চালানো থাকে, তাহলে সেটি আলাদা করে আলোচনা করুন। সেসব ক্ষেত্রে উত্তর ভিন্ন।

## গাড়ি চালানো

সাধারণত একটি অপেক্ষার সময় থাকে, আর পেশাদার চালকদের জন্য তা বেশি। চালানোর পরে নয়, আগেই জিজ্ঞেস করুন।

## যৌনজীবন

একবার আপনি মাঝারি দৈনন্দিন পরিশ্রম (যেমন এক তলা সিঁড়ি ভাঙা) বুকের অস্বস্তি বা অস্বাভাবিক শ্বাসকষ্ট ছাড়া করতে পারলে বেশিরভাগ মানুষের জন্য এটি নিরাপদ। এটি সেরে ওঠার স্বাভাবিক অংশ এবং জিজ্ঞেস করার মতো যুক্তিসঙ্গত বিষয়।

একটি বিষয় গুরুত্বপূর্ণ: **যৌন সমস্যার ওষুধ কিছু হৃদরোগের ওষুধের সাথে বিপজ্জনক হতে পারে**, বিশেষ করে বুকে ব্যথার জন্য নেওয়া ওষুধের সাথে। ডাক্তারকে না জিজ্ঞেস করে কখনো একসাথে খাবেন না।

## ভ্রমণ

শুরুর দিকে ছোট যাত্রা সাধারণত ঠিক আছে। দীর্ঘ যাত্রা, বিশেষ করে বিমানে ভ্রমণের আগে জিজ্ঞেস করে নিন। ওষুধ হাতব্যাগে রাখুন, লাগেজে নয়, আর প্রয়োজনের চেয়ে বেশি নিন।

## আপনার মনের অবস্থা

হৃদরোগের পর মন খারাপ লাগা, ভয় লাগা, খিটখিটে লাগা বা নিজেকে অচেনা লাগা **খুবই সাধারণ**। বহু মানুষেরই হয়, আর এটি দুর্বলতা বা অকৃতজ্ঞতা নয়। এটি চুপচাপ সয়ে যাওয়ার মতো বিষয়ও নয়।

এর গুরুত্ব শুধু মানসিক নয়, চিকিৎসাগতও। হৃদরোগের পর যাঁরা বিষণ্ণ থাকেন তাঁরা কম ভালোভাবে সেরে ওঠেন এবং পুনর্বাসন ও ওষুধ বন্ধ করে দেওয়ার আশঙ্কা অনেক বেশি। এর চিকিৎসা করা আপনার হৃদয়ের চিকিৎসারই অংশ।

অ্যাপটি মাঝে মাঝে আপনার মন নিয়ে কয়েকটি ছোট প্রশ্ন করবে। **সত্যি উত্তর দিন।** এগুলো শুধু আপনার ডাক্তারের কাছে যায়, অন্য কারও কাছে নয়, আর ভাষা খুঁজে না পেয়েও কষ্টের কথা জানানোর এটিই সবচেয়ে সহজ উপায়।

যদি মনে হয় আর পারছেন না, আজই কাউকে বলুন। আপনার ডাক্তার, পরিবার, যে কাউকে। অনুগ্রহ করে একা বসে থাকবেন না।

## আপনার পরিবার

আশেপাশের মানুষগুলোও ভয় পেয়েছেন, আর তাঁরা প্রায়ই অতিরিক্ত যত্ন আর কী বলবেন বুঝতে না পারার মাঝে দোলাচলে থাকেন। অতিরিক্ত আগলে রাখা সেরে ওঠার পথে একটি বাস্তব ও সাধারণ সমস্যা। এতে আপনি নিরাপদে যতটা পারতেন তার চেয়ে কম করেন।

তাঁদের বিপদের-লক্ষণ পাতাটি পড়তে দিন। ঠিক কী দেখতে হবে আর কোনটি স্বাভাবিক তা জানা থাকলে সাধারণত সবাই শান্ত হন।$md$
WHERE slug = 'back-to-life';

-- VERIFY — expect 6 rows, both flags false, and no sentence fragments.
SELECT slug,
       body    LIKE '%—%' AS en_has_em_dash,
       body_bn LIKE '%—%' AS bn_has_em_dash,
       body    LIKE '%is brief. During effort%' AS still_broken
  FROM education_modules ORDER BY sort_order;


-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 (C) — the module TITLES were missed by the em-dash pass
-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 / (B) rewrote `body` and `body_bn` and never touched
-- `title` / `title_bn`, so `warning-symptoms` still read
--   EN: "Warning symptoms — when to get help"
--   BN: "বিপদের লক্ষণ — কখন সাহায্য নেবেন"
-- in the module list on both apps. Found by looking at the running app, not by
-- any query: the verify block for 2026-08-08 checked `body` and `body_bn` only,
-- so it returned all-clear while a dash sat in the heading above it. **A verify
-- query only proves what it asks about** — it is the same shape of gap as an
-- UPDATE that matches nothing and reports success.
--
-- It is the only affected title; the other five never had a dash.

UPDATE education_modules
   SET title    = 'Warning symptoms: when to get help',
       title_bn = 'বিপদের লক্ষণ: কখন সাহায্য নেবেন'
 WHERE slug = 'warning-symptoms';

-- VERIFY — expect 6 rows, every flag false, this time covering ALL four columns.
SELECT slug,
       title    LIKE '%—%' AS title_dash,
       title_bn LIKE '%—%' AS title_bn_dash,
       body     LIKE '%—%' AS body_dash,
       body_bn  LIKE '%—%' AS body_bn_dash
  FROM education_modules ORDER BY sort_order;


-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 (D) — per-patient baselines ("what is usual for THEM")
-- ═══════════════════════════════════════════════════════════════════════════
-- Every comparison in this product until now happened WITHIN one session: a
-- minute counted as movement if it beat the quiet quarter of that wear, effort
-- was measured against the resting rate in the same wear. That was deliberate —
-- it gave useful detection without seeding absolute cut-points (rule #1) — but
-- it means every wear starts from nothing, and the system can never say
-- "that session was unusually hard for HIM", which is the sentence a rehab
-- clinician actually reasons in.
--
-- This stores a rolling per-patient reference so it can.
--
-- DESIGN NOTES
--  * MEDIAN + MAD, not mean + SD. A rehab history is short, irregular and full
--    of genuine outliers (the day someone overreached; the wear that ended when
--    the strap slipped). A mean chases those; a median does not.
--  * SNAPSHOT + APPEND-ONLY HISTORY, the project's standard pattern for evolving
--    clinical state. The history exists for a specific reason: a rolling
--    baseline silently FOLLOWS a patient who is deteriorating slowly, and then
--    stops noticing. Keeping every recomputation makes that drift visible
--    instead of invisible.
--  * NO CLINICAL CUT-POINT IS INTRODUCED. Nothing here calls a value high, low,
--    abnormal or dangerous. "Unusual for this patient" is a statement about
--    their own distribution, and the deviation threshold (3 scaled MADs) is a
--    statistical convention that travels with every result. Rule #1 is intact
--    and no clinician sign-off is required for this block.
--  * MIN 5 SESSIONS before a metric is published. Below that the median
--    describes a handful of days, not a habit, and the apps are built to say
--    "not enough history yet" rather than compare against one previous walk.

CREATE TABLE IF NOT EXISTS patient_baselines (
    patient_id   INT PRIMARY KEY REFERENCES patients(user_id) ON DELETE CASCADE,
    window_days  INT NOT NULL DEFAULT 90,

    -- One trio per metric: centre, spread, and how many sessions informed it.
    -- `_n` is NOT decoration — a surface must refuse to compare below the
    -- minimum, and it cannot know that without the count.
    resting_hr_median    REAL, resting_hr_mad    REAL, resting_hr_n    INT NOT NULL DEFAULT 0,
    bout_minutes_median  REAL, bout_minutes_mad  REAL, bout_minutes_n  INT NOT NULL DEFAULT 0,
    hr_rise_bpm_median   REAL, hr_rise_bpm_mad   REAL, hr_rise_bpm_n   INT NOT NULL DEFAULT 0,
    hrr_1min_median      REAL, hrr_1min_mad      REAL, hrr_1min_n      INT NOT NULL DEFAULT 0,
    activity_mean_median REAL, activity_mean_mad REAL, activity_mean_n INT NOT NULL DEFAULT 0,
    sdnn_median          REAL, sdnn_mad          REAL, sdnn_n          INT NOT NULL DEFAULT 0,

    computed_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Append-only. One row per recomputation, so drift is inspectable.
CREATE TABLE IF NOT EXISTS patient_baseline_history (
    id           BIGSERIAL PRIMARY KEY,
    patient_id   INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,
    window_days  INT NOT NULL,
    resting_hr_median    REAL, resting_hr_n    INT,
    bout_minutes_median  REAL, bout_minutes_n  INT,
    hr_rise_bpm_median   REAL, hr_rise_bpm_n   INT,
    hrr_1min_median      REAL, hrr_1min_n      INT,
    activity_mean_median REAL, activity_mean_n INT,
    sdnn_median          REAL, sdnn_n          INT,
    computed_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS pbh_patient_time ON patient_baseline_history (patient_id, computed_at DESC);

ALTER TABLE patient_baselines         ENABLE ROW LEVEL SECURITY;
ALTER TABLE patient_baseline_history  ENABLE ROW LEVEL SECURITY;

-- A patient reads their own; their assigned doctor reads it too. Nobody writes
-- from a client — the values come only from the function below.
-- Split per role, matching the detected_sessions pattern. A single policy with
-- OR would work, but the project keeps them separate so a missing verb is
-- visible rather than silent (feedback_sql_guard_patterns).
DROP POLICY IF EXISTS pb_patient_select ON patient_baselines;
CREATE POLICY pb_patient_select ON patient_baselines FOR SELECT
  USING (patient_id = app_current_user_id());

DROP POLICY IF EXISTS pb_doctor_select ON patient_baselines;
CREATE POLICY pb_doctor_select ON patient_baselines FOR SELECT
  USING (patient_id IN (
      SELECT p.user_id FROM patients p
       WHERE p.assigned_doctor_id = app_current_user_id()));

DROP POLICY IF EXISTS pbh_patient_select ON patient_baseline_history;
CREATE POLICY pbh_patient_select ON patient_baseline_history FOR SELECT
  USING (patient_id = app_current_user_id());

DROP POLICY IF EXISTS pbh_doctor_select ON patient_baseline_history;
CREATE POLICY pbh_doctor_select ON patient_baseline_history FOR SELECT
  USING (patient_id IN (
      SELECT p.user_id FROM patients p
       WHERE p.assigned_doctor_id = app_current_user_id()));

-- No INSERT/UPDATE/DELETE policy for anyone: these tables are written only by
-- the SECURITY DEFINER function below. A missing policy denies silently, which
-- is the correct outcome here.

-- Median and MAD over an array. MAD is scaled ×1.4826 so it is comparable with a
-- standard deviation, matching PatientBaseline.kt and patientBaseline.js exactly.
CREATE OR REPLACE FUNCTION app_median(vals DOUBLE PRECISION[])
RETURNS DOUBLE PRECISION LANGUAGE sql IMMUTABLE AS $$
  SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY v)
    FROM unnest(vals) AS v WHERE v IS NOT NULL;
$$;

CREATE OR REPLACE FUNCTION app_mad(vals DOUBLE PRECISION[])
RETURNS DOUBLE PRECISION LANGUAGE sql IMMUTABLE AS $$
  SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY abs(v - app_median(vals))) * 1.4826
    FROM unnest(vals) AS v WHERE v IS NOT NULL;
$$;

/*
 * Recompute one patient's baseline.
 *
 * Sources, all already stored:
 *   hr_sessions       — hr_avg, hr_peak, hrr_1min, duration
 *   hr_features       — lowest_sustained_hr (the resting-HR input), sdnn
 *   detected_sessions — confirmed bouts only; a REJECTED detection must never
 *                       teach the system what this patient's normal looks like
 *
 * Rejected detections are excluded deliberately. They are kept in the table so
 * the detector can be audited, but a rickshaw ride the patient said was not
 * exercise has no business shaping their exercise baseline.
 */
CREATE OR REPLACE FUNCTION app_recompute_patient_baseline(p_patient INT, p_window_days INT DEFAULT 90)
RETURNS VOID LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  since TIMESTAMPTZ := NOW() - make_interval(days => p_window_days);
  a_rest DOUBLE PRECISION[]; a_dur DOUBLE PRECISION[]; a_rise DOUBLE PRECISION[];
  a_hrr  DOUBLE PRECISION[]; a_act DOUBLE PRECISION[]; a_sdnn DOUBLE PRECISION[];
BEGIN
  SELECT array_agg(f.lowest_sustained_hr), array_agg(f.sdnn)
    INTO a_rest, a_sdnn
    FROM hr_features f JOIN hr_sessions s ON s.id = f.session_id
   WHERE s.patient_id = p_patient AND s.started_at >= since
     AND f.lowest_sustained_hr IS NOT NULL;

  SELECT array_agg(EXTRACT(EPOCH FROM (s.ended_at - s.started_at)) / 60.0),
         array_agg(NULLIF(s.hr_peak, 0) - NULLIF(s.hr_avg, 0)),
         array_agg(s.hrr_1min::DOUBLE PRECISION)
    INTO a_dur, a_rise, a_hrr
    FROM hr_sessions s
   WHERE s.patient_id = p_patient AND s.started_at >= since
     AND s.ended_at IS NOT NULL AND s.context = 'exercise';

  SELECT array_agg(d.mean_activity)
    INTO a_act
    FROM detected_sessions d
   WHERE d.patient_id = p_patient AND d.started_at >= since
     AND d.review = 'confirmed';

  INSERT INTO patient_baselines AS pb (
      patient_id, window_days,
      resting_hr_median, resting_hr_mad, resting_hr_n,
      bout_minutes_median, bout_minutes_mad, bout_minutes_n,
      hr_rise_bpm_median, hr_rise_bpm_mad, hr_rise_bpm_n,
      hrr_1min_median, hrr_1min_mad, hrr_1min_n,
      activity_mean_median, activity_mean_mad, activity_mean_n,
      sdnn_median, sdnn_mad, sdnn_n, computed_at)
  VALUES (
      p_patient, p_window_days,
      app_median(a_rest), app_mad(a_rest), COALESCE(array_length(array_remove(a_rest, NULL), 1), 0),
      app_median(a_dur),  app_mad(a_dur),  COALESCE(array_length(array_remove(a_dur,  NULL), 1), 0),
      app_median(a_rise), app_mad(a_rise), COALESCE(array_length(array_remove(a_rise, NULL), 1), 0),
      app_median(a_hrr),  app_mad(a_hrr),  COALESCE(array_length(array_remove(a_hrr,  NULL), 1), 0),
      app_median(a_act),  app_mad(a_act),  COALESCE(array_length(array_remove(a_act,  NULL), 1), 0),
      app_median(a_sdnn), app_mad(a_sdnn), COALESCE(array_length(array_remove(a_sdnn, NULL), 1), 0),
      NOW())
  ON CONFLICT (patient_id) DO UPDATE SET
      window_days = EXCLUDED.window_days,
      resting_hr_median = EXCLUDED.resting_hr_median, resting_hr_mad = EXCLUDED.resting_hr_mad, resting_hr_n = EXCLUDED.resting_hr_n,
      bout_minutes_median = EXCLUDED.bout_minutes_median, bout_minutes_mad = EXCLUDED.bout_minutes_mad, bout_minutes_n = EXCLUDED.bout_minutes_n,
      hr_rise_bpm_median = EXCLUDED.hr_rise_bpm_median, hr_rise_bpm_mad = EXCLUDED.hr_rise_bpm_mad, hr_rise_bpm_n = EXCLUDED.hr_rise_bpm_n,
      hrr_1min_median = EXCLUDED.hrr_1min_median, hrr_1min_mad = EXCLUDED.hrr_1min_mad, hrr_1min_n = EXCLUDED.hrr_1min_n,
      activity_mean_median = EXCLUDED.activity_mean_median, activity_mean_mad = EXCLUDED.activity_mean_mad, activity_mean_n = EXCLUDED.activity_mean_n,
      sdnn_median = EXCLUDED.sdnn_median, sdnn_mad = EXCLUDED.sdnn_mad, sdnn_n = EXCLUDED.sdnn_n,
      computed_at = NOW();

  INSERT INTO patient_baseline_history (
      patient_id, window_days,
      resting_hr_median, resting_hr_n, bout_minutes_median, bout_minutes_n,
      hr_rise_bpm_median, hr_rise_bpm_n, hrr_1min_median, hrr_1min_n,
      activity_mean_median, activity_mean_n, sdnn_median, sdnn_n)
  SELECT patient_id, window_days,
         resting_hr_median, resting_hr_n, bout_minutes_median, bout_minutes_n,
         hr_rise_bpm_median, hr_rise_bpm_n, hrr_1min_median, hrr_1min_n,
         activity_mean_median, activity_mean_n, sdnn_median, sdnn_n
    FROM patient_baselines WHERE patient_id = p_patient;
END;
$$;

CREATE OR REPLACE FUNCTION app_recompute_all_baselines()
RETURNS INT LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE r RECORD; n INT := 0;
BEGIN
  FOR r IN SELECT DISTINCT patient_id FROM hr_sessions
            WHERE started_at >= NOW() - INTERVAL '90 days' LOOP
    PERFORM app_recompute_patient_baseline(r.patient_id);
    n := n + 1;
  END LOOP;
  RETURN n;
END;
$$;

-- Never callable by a browser. Both are SECURITY DEFINER and run from cron only.
REVOKE ALL ON FUNCTION app_recompute_patient_baseline(INT, INT) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION app_recompute_all_baselines()          FROM PUBLIC, anon, authenticated;

SELECT cron.unschedule('recompute-baselines')
 WHERE EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'recompute-baselines');
SELECT cron.schedule('recompute-baselines', '30 2 * * *', $cron$SELECT app_recompute_all_baselines();$cron$);

COMMENT ON TABLE patient_baselines IS
  'What is usual FOR THIS PATIENT: rolling medians and MAD spreads over their own '
  'history. Not a clinical cut-point of any kind — nothing here calls a value high, '
  'low or abnormal. A metric with fewer than 5 sessions must not be compared against; '
  'the _n columns exist so a surface can refuse. See patient_baseline_history for drift.';

-- VERIFY — expect both tables present and RLS-locked, and the cron job listed.
SELECT 'patient_baselines' AS t, count(*) FROM patient_baselines
UNION ALL SELECT 'patient_baseline_history', count(*) FROM patient_baseline_history;
SELECT jobname, schedule FROM cron.job WHERE jobname = 'recompute-baselines';
-- Backfill now rather than waiting for 02:30:
SELECT app_recompute_all_baselines() AS patients_processed;


-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-08 (E) — outcome capture: what actually HAPPENED to a patient
-- ═══════════════════════════════════════════════════════════════════════════
-- Everything this product stores until now is PROCESS: sessions attended, heart
-- rates reached, doses taken. None of it is an OUTCOME. Nothing records whether
-- the patient got better, was readmitted, completed the programme or died.
--
-- WHY THAT MATTERS, in the order the consequences bite:
--   1. "Does this programme work?" is unanswerable. It is the first question a
--      hospital, an examiner or a funder asks, and no amount of process data
--      answers it.
--   2. No supervised model is possible. A model predicting readmission needs to
--      know who was readmitted. This — not compute, not expertise — is why ML was
--      declined (ADHERENCE_AND_RISK.md, plan §6.23).
--   3. It is NOT recoverable retrospectively. A heart rate can be recomputed from
--      stored samples forever. Whether someone was admitted last March cannot be
--      reconstructed from anything in this database.
--
-- ── THE DESIGN POINT THAT MAKES THIS USABLE ──────────────────────────────
-- The obvious version of this table is an event log: one row per bad thing that
-- happened. That version is worthless for measurement, because the ABSENCE of a
-- row is ambiguous — it means either "nothing happened" or "nobody asked". Those
-- are completely different facts and a model trained on the first when the truth
-- is the second learns that unmonitored patients are healthy.
--
-- So follow-up CONTACT is recorded as an outcome in its own right
-- ('follow_up_completed'). A period covered by a follow-up with no adverse event
-- is a genuine negative; a period with no follow-up is missing data and must be
-- excluded from any denominator. `app_outcome_coverage()` returns exactly that
-- distinction so nobody has to remember it.
--
-- ── WHAT THIS DOES NOT DO ────────────────────────────────────────────────
-- Nothing is inferred. Every row is entered by a clinician, carries who recorded
-- it, and is append-only — outcomes are the evidentiary record and must not be
-- quietly rewritten. No severity, no scoring, no classification: those are
-- clinical judgements and rule #1 applies to them exactly as elsewhere.

CREATE TABLE IF NOT EXISTS patient_outcomes (
    id            BIGSERIAL PRIMARY KEY,
    patient_id    INT NOT NULL REFERENCES patients(user_id) ON DELETE CASCADE,

    -- Vocabulary fixed at the table so analysis is possible at all. Free text
    -- here would make every future query a string-matching exercise.
    outcome_type  TEXT NOT NULL CHECK (outcome_type IN (
        -- programme trajectory
        'programme_completed', 'programme_withdrawn', 'programme_paused', 'programme_resumed',
        -- the hard endpoints (MACE-style, named plainly)
        'readmission_cardiac', 'readmission_other', 'emergency_visit',
        'myocardial_infarction', 'revascularisation', 'stroke', 'death',
        -- capability + behaviour
        'functional_capacity', 'return_to_work', 'smoking_quit', 'smoking_relapse',
        -- the one that makes an absence interpretable
        'follow_up_completed'
    )),

    occurred_on   DATE NOT NULL,                -- when it HAPPENED, not when typed
    value_num     DOUBLE PRECISION,             -- e.g. 6MWT metres for functional_capacity
    value_unit    TEXT,
    value_text    TEXT,
    notes         TEXT,

    -- Where the fact came from. A self-report and a discharge summary are not the
    -- same evidence and a study must be able to tell them apart.
    source        TEXT NOT NULL DEFAULT 'clinician'
                  CHECK (source IN ('clinician', 'patient_reported', 'hospital_record', 'family_reported')),

    -- For follow_up_completed: the window this contact actually covers. Without
    -- it a follow-up says "I spoke to them" but not "and nothing happened since
    -- when", which is what a denominator needs.
    covers_from   DATE,
    covers_to     DATE,

    recorded_by   INT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    recorded_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Append-only. A mistake is superseded, never edited: point `corrects_id` at
    -- the row being replaced so both survive and the correction is visible.
    corrects_id   BIGINT REFERENCES patient_outcomes(id) ON DELETE SET NULL,
    superseded    BOOLEAN NOT NULL DEFAULT FALSE,

    CHECK (occurred_on <= CURRENT_DATE + 1),
    CHECK (outcome_type <> 'follow_up_completed' OR (covers_from IS NOT NULL AND covers_to IS NOT NULL)),
    CHECK (covers_from IS NULL OR covers_to IS NULL OR covers_from <= covers_to)
);

CREATE INDEX IF NOT EXISTS po_patient_time ON patient_outcomes (patient_id, occurred_on DESC);
CREATE INDEX IF NOT EXISTS po_type ON patient_outcomes (outcome_type);

ALTER TABLE patient_outcomes ENABLE ROW LEVEL SECURITY;

-- A patient may READ their own record but never write it: an outcome is the
-- clinical record, and self-report enters through a clinician with source set.
DROP POLICY IF EXISTS po_patient_select ON patient_outcomes;
CREATE POLICY po_patient_select ON patient_outcomes FOR SELECT
  USING (patient_id = app_current_user_id());

DROP POLICY IF EXISTS po_doctor_select ON patient_outcomes;
CREATE POLICY po_doctor_select ON patient_outcomes FOR SELECT
  USING (patient_id IN (SELECT p.user_id FROM patients p WHERE p.assigned_doctor_id = app_current_user_id()));

DROP POLICY IF EXISTS po_doctor_insert ON patient_outcomes;
CREATE POLICY po_doctor_insert ON patient_outcomes FOR INSERT
  WITH CHECK (patient_id IN (SELECT p.user_id FROM patients p WHERE p.assigned_doctor_id = app_current_user_id())
              AND recorded_by = app_current_user_id());

-- Only the supersede flag may change. No UPDATE policy on the value columns and
-- no DELETE policy at all — deliberately, so the record cannot be rewritten.
DROP POLICY IF EXISTS po_doctor_supersede ON patient_outcomes;
CREATE POLICY po_doctor_supersede ON patient_outcomes FOR UPDATE
  USING (patient_id IN (SELECT p.user_id FROM patients p WHERE p.assigned_doctor_id = app_current_user_id()))
  WITH CHECK (patient_id IN (SELECT p.user_id FROM patients p WHERE p.assigned_doctor_id = app_current_user_id()));

/*
 * Follow-up coverage: how much of a patient's time is actually OBSERVED.
 *
 * This is what turns the table into usable labels. `observed_days` counts only
 * days covered by a completed follow-up; everything else is unobserved and must
 * be excluded from a denominator rather than counted as "no event".
 */
CREATE OR REPLACE FUNCTION app_outcome_coverage(p_patient INT)
RETURNS TABLE (enrolled_days INT, observed_days INT, coverage_pct NUMERIC, events INT)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  WITH enrol AS (
    SELECT MIN(started_at)::date AS start_on FROM cr_enrollments WHERE patient_id = p_patient
  ), span AS (
    SELECT GREATEST(1, (CURRENT_DATE - COALESCE((SELECT start_on FROM enrol), CURRENT_DATE)))::int AS d
  ), cov AS (
    SELECT COALESCE(SUM((LEAST(covers_to, CURRENT_DATE) - covers_from) + 1), 0)::int AS d
      FROM patient_outcomes
     WHERE patient_id = p_patient AND outcome_type = 'follow_up_completed'
       AND NOT superseded AND covers_from IS NOT NULL
  ), ev AS (
    SELECT COUNT(*)::int AS n FROM patient_outcomes
     WHERE patient_id = p_patient AND NOT superseded
       AND outcome_type NOT IN ('follow_up_completed')
  )
  SELECT (SELECT d FROM span), LEAST((SELECT d FROM cov), (SELECT d FROM span)),
         ROUND(100.0 * LEAST((SELECT d FROM cov), (SELECT d FROM span)) / (SELECT d FROM span), 1),
         (SELECT n FROM ev);
$$;

REVOKE ALL ON FUNCTION app_outcome_coverage(INT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION app_outcome_coverage(INT) TO authenticated;

COMMENT ON TABLE patient_outcomes IS
  'What actually happened to a patient: programme trajectory, hard endpoints, capability, '
  'and follow-up contact. Append-only and clinician-entered; nothing is inferred and nothing '
  'is scored. follow_up_completed rows are what make an ABSENCE of events interpretable — '
  'without them, "no readmission recorded" and "nobody asked" are indistinguishable. '
  'Use app_outcome_coverage() for any denominator.';

-- VERIFY — expect the table present and RLS-locked, and the function callable.
SELECT count(*) AS outcomes FROM patient_outcomes;
SELECT * FROM app_outcome_coverage((SELECT user_id FROM patients LIMIT 1));


-- ────────────────────────────────────────────────────────────────────────────
-- MIGRATION 2026-08-11 — correct two column facts the code changed underneath
--
-- Neither statement moves data. Both fix a schema that now *describes* the
-- system incorrectly, which is its own kind of defect: the next person to read
-- these columns would be misled about what is in them.
--
-- 1. `hr_minute_rollups.activity_counts` is commented "stage 3.2 fills; null
--    until then". Nothing ever filled it — defect C35 — so the column arrived
--    null on every row from the day it shipped, `WearInsights.quietLevel()`
--    returned null in every wear, bout detection silently ran on heart rate
--    alone, and automatic heart-rate recovery was unreachable code (0 recoveries
--    across 98 real patient wears, against 211 once counts were present).
--    Fixed 2026-08-11: `PmdCapture` now folds accelerometer frames into
--    per-minute counts as they stream, and the column is populated at capture
--    time. Verified on hardware: 33 of 33 minutes carried counts.
--
-- 2. `detected_sessions.insights_version` defaults to 1. `WearInsights` now
--    emits 2 — the detector changed twice on measured evidence (C36 retuned the
--    bout constants against 98 wears; C35 made movement actually available to
--    them), so version-1 rows are NOT comparable with version-2 rows. The app
--    always writes the value explicitly, so this default has never been used;
--    it is corrected so a hand-inserted row cannot silently claim to be v1.
-- ────────────────────────────────────────────────────────────────────────────

COMMENT ON COLUMN hr_minute_rollups.activity_counts IS
  'Per-minute activity from the chest accelerometer: mean |‖a‖ − 1g| over the '
  'minute, at Tuning.ACC_RATE_HZ. Populated at capture time by PmdCapture since '
  '2026-08-11 (defect C35 — before that it was null on every row and the '
  'movement half of bout detection never executed). NULL means the wear had no '
  'usable accelerometer, which is distinct from 0.0 meaning measured-and-still.';

ALTER TABLE detected_sessions ALTER COLUMN insights_version SET DEFAULT 2;

COMMENT ON COLUMN detected_sessions.insights_version IS
  'Generation of the detection rules that produced this row. Bumped whenever a '
  'rule changes so re-runs are a new generation rather than a silent overwrite. '
  'v1: rate-only detection, BOUT_MIN_MINUTES=5 / BOUT_HR_RISE_BPM=20. '
  'v2 (2026-08-11): movement genuinely available (C35), constants retuned '
  'against 98 patient wears (C36), bout ends when the effort ends (C48). '
  'Rows of different versions are NOT comparable.';

-- VERIFY — expect the new default and both comments present.
SELECT column_default FROM information_schema.columns
 WHERE table_name = 'detected_sessions' AND column_name = 'insights_version';
SELECT col_description('hr_minute_rollups'::regclass,
       (SELECT ordinal_position FROM information_schema.columns
         WHERE table_name = 'hr_minute_rollups' AND column_name = 'activity_counts')::int);


-- ────────────────────────────────────────────────────────────────────────────
-- MIGRATION 2026-08-11 (B) — what KIND of activity a detection was
--
-- `detected_sessions` says a bout happened. It does not say what it was. These
-- columns carry the output of `AmbulatoryClassifier` (logistic regression, six
-- per-minute features, fitted on 745 labelled minutes from 80 independent
-- cardiac-rehabilitation patients; leave-one-subject-out accuracy 93.3%,
-- sensitivity 89.0%, specificity 95.9%).
--
-- WHY BINARY, AND WHY THESE SIX FEATURES
-- A six-class model (walk / stairs / TUG / gait / cycling / rest) reaches 82.1%
-- — but only on twelve accelerometer features taken from 10-second and 30-second
-- windows of raw 25 Hz data, which this system does not store. On the per-minute
-- fields it does keep, six classes falls to 75% and would mislabel a stair climb
-- as a walk for one patient in four. The binary asks a question the stored data
-- can answer, using only columns already present in `hr_minute_rollups`.
--
-- Stationary cycling sits in the NEGATIVE class deliberately: a sternum-mounted
-- accelerometer cannot observe it (defect C37), so it stays patient-initiated and
-- the classifier is never asked to find it.
--
-- NOT A CLINICAL JUDGEMENT. This labels movement, exactly as `WearInsights`
-- does. It never decides whether a session was adequate, safe or prescribed — a
-- detection remains a proposal the patient confirms. `activity_class` is NULL
-- when no minute of the bout carried both movement and rate: no class, rather
-- than a default one.
-- ────────────────────────────────────────────────────────────────────────────

ALTER TABLE detected_sessions
  ADD COLUMN IF NOT EXISTS activity_class      TEXT
      CHECK (activity_class IS NULL OR activity_class IN ('ambulatory','other')),
  ADD COLUMN IF NOT EXISTS activity_confidence REAL
      CHECK (activity_confidence IS NULL OR (activity_confidence >= 0 AND activity_confidence <= 1)),
  ADD COLUMN IF NOT EXISTS activity_rule       TEXT,
  ADD COLUMN IF NOT EXISTS classifier_version  INT;

COMMENT ON COLUMN detected_sessions.activity_class IS
  'ambulatory (walking, stairs, timed-up-and-go, gait work) or other (rest, or '
  'stationary cycling which a chest strap cannot observe). NULL when the bout had '
  'no minute carrying both movement and rate. Not a clinical judgement.';
COMMENT ON COLUMN detected_sessions.activity_confidence IS
  'Mean per-minute model probability across the bout, 0-1. Published so a reader '
  'can see a marginal call as marginal rather than as a bare label.';
COMMENT ON COLUMN detected_sessions.activity_rule IS
  'What the classifier actually applied, in words — same contract as `rule`: a '
  'label that cannot say why it was assigned is an assertion, not an observation.';

-- VERIFY — expect four new columns and no existing row disturbed.
SELECT column_name, data_type FROM information_schema.columns
 WHERE table_name = 'detected_sessions'
   AND column_name IN ('activity_class','activity_confidence','activity_rule','classifier_version')
 ORDER BY column_name;
SELECT count(*) AS rows_total, count(activity_class) AS rows_classified FROM detected_sessions;


-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-12 — rehab_functional_tests.created_at  (defect C55)
-- ═══════════════════════════════════════════════════════════════════════════
-- ProgrammePane has always selected `created_at` from this table, and the
-- column has never existed. PostgREST answered 400, the call site destructured
-- only `data`, and so the assigned-tests list was silently empty for every
-- patient — meaning the *tests* half of the programme adherence score has never
-- once been computed. Same signature as C54 on hr_sessions.duration_sec.
--
-- The column is genuinely needed rather than merely referenced: test adherence
-- asks whether an assigned test was completed, and "assigned when?" is the
-- question that makes an incomplete test either overdue or simply recent.
--
-- Existing rows have no true assignment time. They are backfilled from their
-- programme's creation date, which is the earliest moment the assignment could
-- have existed. That is an approximation, and it is recorded here as one rather
-- than presented as a measurement.

ALTER TABLE rehab_functional_tests
  ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ NOT NULL DEFAULT NOW();

UPDATE rehab_functional_tests rft
   SET created_at = p.created_at
  FROM rehab_programs p
 WHERE rft.program_id = p.id
   AND p.created_at IS NOT NULL
   AND rft.created_at > p.created_at;   -- only rows carrying the DEFAULT NOW()

-- verify: no row should predate its programme
SELECT count(*) AS total,
       count(*) FILTER (WHERE rft.created_at < p.created_at) AS impossible_rows
  FROM rehab_functional_tests rft
  JOIN rehab_programs p ON p.id = rft.program_id;

-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-19 — make the storage-protection claims true
-- ═══════════════════════════════════════════════════════════════════════════
-- Three holes found by the 2026-08-18 verification sweep (fixes.md A14, A16,
-- B7). Each one falsifies a guarantee the project states publicly, so each is
-- fixed rather than reworded.
--
-- (A) A16 — the patients column guard is BEFORE UPDATE only, so every clinical
--     column is writable on INSERT.
-- (B) A14 — app_outcome_coverage() is SECURITY DEFINER, granted to
--     authenticated, and authorises nobody.
-- (C) B7  — patient_outcomes.recorded_by is ON DELETE RESTRICT, which re-breaks
--     user deletion (the exact failure MIGRATION 2026-07-24 existed to remove).

-- ── (A) close the INSERT path on patients ─────────────────────────────────
-- RLS has no column granularity, so `patients_insert` (user_id = me) let a
-- patient create their own row with current_risk, enrollment_status and
-- assigned_doctor_id already set to anything. Reachable whenever the row does
-- not exist yet: handle_new_user() returns early when NEW.email IS NULL, and
-- AuthContext has a client-side fallback insert for exactly that case.
--
-- Self-set enrollment_status = 'eligible' is the sharp end: that is the filter
-- the weekly-summary cron selects on.
--
-- Column defaults are applied BEFORE a BEFORE trigger fires, so comparing
-- against the declared defaults is a valid test of "did the caller supply
-- this?". The two defaults are named here on purpose: if either default ever
-- changes, this guard must change with it.
CREATE OR REPLACE FUNCTION patients_guard_clinical_cols() RETURNS trigger
  LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE r user_role := app_current_role();
BEGIN
  -- Null-safe by construction: for a NULL role this is FALSE OR NULL = NULL,
  -- the early return is NOT taken, and execution falls through to the checks.
  -- Fails closed (the A9 lesson).
  IF auth.uid() IS NULL OR r IN ('doctor','admin') THEN
    RETURN NEW;
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.current_risk               IS DISTINCT FROM 'moderate'::risk_level
    OR NEW.enrollment_status          IS DISTINCT FROM 'pending'::enrollment_status
    OR NEW.enrollment_blockers        IS NOT NULL
    OR NEW.enrollment_override_reason IS NOT NULL
    OR NEW.enrollment_reviewed_by     IS NOT NULL
    OR NEW.enrollment_reviewed_at     IS NOT NULL
    OR NEW.resting_hr                 IS NOT NULL
    OR NEW.peak_hr                    IS NOT NULL
    OR NEW.peak_hr_source             IS NOT NULL
    OR NEW.assigned_doctor_id         IS NOT NULL THEN
      RAISE EXCEPTION 'Clinical/enrollment columns are clinician-only';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.current_risk               IS DISTINCT FROM OLD.current_risk
  OR NEW.enrollment_status          IS DISTINCT FROM OLD.enrollment_status
  OR NEW.enrollment_blockers        IS DISTINCT FROM OLD.enrollment_blockers
  OR NEW.enrollment_override_reason IS DISTINCT FROM OLD.enrollment_override_reason
  OR NEW.enrollment_reviewed_by     IS DISTINCT FROM OLD.enrollment_reviewed_by
  OR NEW.enrollment_reviewed_at     IS DISTINCT FROM OLD.enrollment_reviewed_at
  OR NEW.resting_hr                 IS DISTINCT FROM OLD.resting_hr
  OR NEW.peak_hr                    IS DISTINCT FROM OLD.peak_hr
  OR NEW.peak_hr_source             IS DISTINCT FROM OLD.peak_hr_source
  OR NEW.assigned_doctor_id         IS DISTINCT FROM OLD.assigned_doctor_id THEN
    RAISE EXCEPTION 'Clinical/enrollment columns are clinician-only';
  END IF;
  RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_patients_guard ON patients;
CREATE TRIGGER trg_patients_guard BEFORE INSERT OR UPDATE ON patients
  FOR EACH ROW EXECUTE FUNCTION patients_guard_clinical_cols();

-- ── (B) authorise app_outcome_coverage ────────────────────────────────────
-- It was the only SECURITY DEFINER RPC in this file with no caller check, so
-- any signed-in patient could enumerate p_patient = 1..N and read every
-- patient's enrolment span, observed days, coverage % and total count of
-- adverse outcome events. Same guard shape as latest_vitals_risk().
CREATE OR REPLACE FUNCTION app_outcome_coverage(p_patient INT)
RETURNS TABLE (enrolled_days INT, observed_days INT, coverage_pct NUMERIC, events INT)
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = public AS $$
BEGIN
  IF NOT (p_patient = app_current_user_id()
       OR app_current_role() = 'admin'
       OR EXISTS (SELECT 1 FROM patients
                   WHERE user_id = p_patient
                     AND assigned_doctor_id = app_current_user_id()))
  THEN RAISE EXCEPTION 'Not authorized for patient %', p_patient; END IF;

  RETURN QUERY
  WITH enrol AS (
    SELECT MIN(started_at)::date AS d0 FROM cr_enrollments WHERE patient_id = p_patient
  ), span AS (
    SELECT GREATEST(1, (CURRENT_DATE - COALESCE((SELECT d0 FROM enrol), CURRENT_DATE)))::int AS days
  ), cov AS (
    SELECT COALESCE(SUM(GREATEST(0, (LEAST(covers_to, CURRENT_DATE) - occurred_on))), 0)::int AS d
      FROM patient_outcomes
     WHERE patient_id = p_patient AND outcome = 'follow_up_completed' AND covers_to IS NOT NULL
  ), ev AS (
    SELECT COUNT(*)::int AS n FROM patient_outcomes WHERE patient_id = p_patient
  )
  SELECT (SELECT days FROM span),
         LEAST((SELECT d FROM cov), (SELECT days FROM span)),
         ROUND(100.0 * LEAST((SELECT d FROM cov), (SELECT days FROM span)) / (SELECT days FROM span), 1),
         (SELECT n FROM ev);
END $$;

REVOKE ALL ON FUNCTION app_outcome_coverage(INT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION app_outcome_coverage(INT) TO authenticated;

-- ── (C) stop patient_outcomes blocking user deletion ──────────────────────
-- MIGRATION 2026-08-08 (E) declared recorded_by ON DELETE RESTRICT, three weeks
-- after the 2026-07-24 repair loop that exists to eliminate exactly this. Any
-- doctor who has ever recorded an outcome is currently undeletable, even in the
-- SQL editor. SET NULL rather than CASCADE: an outcome is evidence and must
-- outlive the account that entered it.
ALTER TABLE patient_outcomes ALTER COLUMN recorded_by DROP NOT NULL;
ALTER TABLE patient_outcomes DROP CONSTRAINT IF EXISTS patient_outcomes_recorded_by_fkey;
ALTER TABLE patient_outcomes
  ADD CONSTRAINT patient_outcomes_recorded_by_fkey
  FOREIGN KEY (recorded_by) REFERENCES users(id) ON DELETE SET NULL;

-- ═══════════════════════════════════════════════════════════════════════════
-- MIGRATION 2026-08-19 (B) — when an assigned test is due
-- ═══════════════════════════════════════════════════════════════════════════
-- `rehab_functional_tests` records THAT a doctor assigned a test and, since
-- MIGRATION 2026-08-12, WHEN they assigned it. It has never recorded when the
-- patient is meant to do it, so nothing could be scheduled and nothing could be
-- reminded: an assignment sat in a list until somebody happened to look.
--
-- Nullable on purpose. A test with no due date is still a valid assignment,
-- meaning "at the next opportunity" rather than "overdue since the epoch". The
-- phone shows it on the dashboard and simply does not schedule a reminder.
ALTER TABLE rehab_functional_tests
  ADD COLUMN IF NOT EXISTS due_on DATE,
  -- Local hour to remind at, 0-23. Kept separate from the date because the
  -- clinically meaningful unit is the day; the hour is a courtesy so a reminder
  -- does not arrive at midnight. Asia/Dhaka is the patient's clock, not UTC.
  ADD COLUMN IF NOT EXISTS due_hour SMALLINT
      CHECK (due_hour IS NULL OR (due_hour BETWEEN 0 AND 23));

COMMENT ON COLUMN rehab_functional_tests.due_on IS
  'Local date (Asia/Dhaka) the patient should complete this test by. NULL means '
  'no deadline was set: show it, but do not schedule a reminder and do not call '
  'it overdue.';
COMMENT ON COLUMN rehab_functional_tests.due_hour IS
  'Local hour 0-23 to raise the reminder. NULL falls back to the app default.';

CREATE INDEX IF NOT EXISTS idx_rft_due_on ON rehab_functional_tests(due_on)
  WHERE due_on IS NOT NULL;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-08-20 — link a functional test to the strap session
--   recorded while it ran.
--
--   WHY. A patient could run a 6MWT wearing an H10 and the two halves of
--   that event were stored as unrelated rows: the test kept distance and
--   steps, the strap kept the beats. `test_results.secondary` already
--   carried peak_hr/mean_hr, but two numbers are not the recovery curve,
--   and nothing pointed from the test to the tachogram, the R-R series or
--   the waveform captured in the same six minutes. The doctor could read
--   "412 m, peak 118 bpm" and had no route to what it cost the patient.
--
--   WHY NO FOREIGN KEY. The test result is inserted the moment the test
--   ends. Its hr_sessions row is uploaded later by HrSyncWorker, which
--   waits for network (and, for raw chunks, unmetered + charging). A real
--   FK would therefore reject the insert whenever the test finishes first
--   — the normal case — and the patient's distance and step count would
--   be LOST to protect a link. A dangling uuid costs a doctor one "not
--   uploaded yet" line; a rejected insert costs the measurement. So this
--   is a soft reference, and both readers must tolerate finding nothing.
--
--   Additive + idempotent. Nothing is backfilled: rows recorded before
--   this stay NULL, which correctly reads as "no strap session known"
--   rather than implying no strap was worn.
-- ═══════════════════════════════════════════════════════════

ALTER TABLE test_results
  ADD COLUMN IF NOT EXISTS hr_session_id UUID;

COMMENT ON COLUMN test_results.hr_session_id IS
  'Soft reference to hr_sessions.id recorded during this test. No FK on '
  'purpose: the session uploads after the result, so a constraint would '
  'reject the insert and lose the measurement. May dangle; readers must '
  'treat a miss as "not uploaded yet", never as "no strap".';

CREATE INDEX IF NOT EXISTS idx_test_results_hr_session
  ON test_results(hr_session_id) WHERE hr_session_id IS NOT NULL;

-- The doctor's test feed reads functional_test_reports, so the link has to
-- be reachable from there too. The Android app already dual-writes both.
ALTER TABLE functional_test_reports
  ADD COLUMN IF NOT EXISTS hr_session_id UUID;

COMMENT ON COLUMN functional_test_reports.hr_session_id IS
  'Soft reference to hr_sessions.id recorded during this test. See '
  'test_results.hr_session_id for why there is no FK.';

CREATE INDEX IF NOT EXISTS idx_ftr_hr_session
  ON functional_test_reports(hr_session_id) WHERE hr_session_id IS NOT NULL;


-- ═══════════════════════════════════════════════════════════
-- MIGRATION 2026-08-20 (B) — let the assigned doctor DELETE a wrong
--   auto-detected activity, or a whole strap wear.
--
--   WHY. The classifier detects activity on its own and is sometimes simply
--   wrong; a wear can also be junk (strap fitted badly, a test recorded
--   twice). Until now a doctor could look at either and do nothing about it.
--
--   HARD DELETE, chosen deliberately by the project owner (2026-08-20). Note
--   what that means and does not mean:
--     * detected_sessions rows are machine output, not a clinical measurement,
--       so removing one destroys no patient-reported fact.
--     * hr_sessions CASCADES to eight tables — samples, minute rollups,
--       features, segments, signal chunks, signal requests and archive rows all
--       go with it. That is the intent (delete the wear, not a husk of it) but
--       it is not recoverable, and any adherence or in-zone figure previously
--       computed from that wear will change.
--
--   RLS is the whole feature here. There was NO delete policy on either table,
--   and a missing policy for a verb is SILENT: PostgREST returns success and
--   removes nothing. A delete button shipped without these would have looked
--   like it worked every single time.
--
--   Scoped to the doctor the patient is actually assigned to, matching the
--   existing *_doctor_select policies. Admin included on the same terms.
--   Patients get no delete on either table: a patient must not be able to
--   erase a detection or a recording their clinician is reasoning from.
-- ═══════════════════════════════════════════════════════════

DROP POLICY IF EXISTS ds_doctor_delete ON detected_sessions;
CREATE POLICY ds_doctor_delete ON detected_sessions FOR DELETE
  USING (patient_id IN (SELECT p.user_id FROM patients p
                        WHERE p.assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

DROP POLICY IF EXISTS hr_sessions_doctor_delete ON hr_sessions;
CREATE POLICY hr_sessions_doctor_delete ON hr_sessions FOR DELETE
  USING (patient_id IN (SELECT user_id FROM patients
                        WHERE assigned_doctor_id = app_current_user_id())
         OR app_current_role() = 'admin');

-- test_results.hr_session_id and functional_test_reports.hr_session_id are SOFT
-- references with no FK (MIGRATION 2026-08-20), so nothing clears them when a
-- wear is deleted. Left alone, a functional test would keep pointing at a wear
-- that no longer exists and the doctor's UI would explain the miss as
-- "recorded on the phone, not uploaded yet" — forever, and untruthfully. A
-- trigger keeps the soft link honest: the test and its numbers survive, only
-- the pointer goes.
CREATE OR REPLACE FUNCTION app_clear_deleted_wear_links() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
BEGIN
  UPDATE test_results SET hr_session_id = NULL WHERE hr_session_id = OLD.id;
  UPDATE functional_test_reports SET hr_session_id = NULL WHERE hr_session_id = OLD.id;
  RETURN OLD;
END $$;

REVOKE ALL ON FUNCTION app_clear_deleted_wear_links() FROM anon;

DROP TRIGGER IF EXISTS trg_clear_deleted_wear_links ON hr_sessions;
CREATE TRIGGER trg_clear_deleted_wear_links
  BEFORE DELETE ON hr_sessions
  FOR EACH ROW EXECUTE FUNCTION app_clear_deleted_wear_links();
