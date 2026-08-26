import { Routes, Route, Navigate } from 'react-router-dom';
import { useAuth } from './context/AuthContext';

// Auth pages
import Landing from './pages/Landing';
import Login from './pages/auth/Login';
import Signup from './pages/auth/Signup';
import AuthCallback from './pages/auth/AuthCallback';
import ResetPassword from './pages/auth/ResetPassword';

// Patient pages
import PatientLayout from './pages/patient/PatientLayout';
import PatientDashboard from './pages/patient/Dashboard';
import PatientVitals from './pages/patient/Vitals';
import PatientExercise from './pages/patient/Exercise';
import PatientMedication from './pages/patient/Medication';
import PatientRecords from './pages/patient/Records';
import AIChat from './pages/patient/Chat';
import Profile from './pages/Profile';

// Doctor pages
import DoctorLayout from './pages/doctor/DoctorLayout';
import DoctorDashboard from './pages/doctor/Dashboard';
import DoctorPatients from './pages/doctor/Patients';
import DoctorExercisePlan from './pages/doctor/ExercisePlan';
import DoctorTestPlan from './pages/doctor/TestPlan';
import DoctorConsultations from './pages/doctor/Consultations';
import DoctorMedications from './pages/doctor/Medications';

function ProtectedRoute({ children, requiredRole }) {
  const { user, profile, loading } = useAuth();

  if (loading) {
    return (
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', minHeight: '100vh', background: 'var(--bg)' }}>
        <div style={{ textAlign: 'center' }}>
          <div style={{ width: 48, height: 48, border: '4px solid var(--border)', borderTopColor: 'var(--teal)', borderRadius: '50%', animation: 'spin 0.8s linear infinite', margin: '0 auto 16px' }} />
          <p style={{ color: 'var(--text-secondary)', fontSize: 14 }}>Loading...</p>
          <style>{`@keyframes spin { to { transform: rotate(360deg); } }`}</style>
        </div>
      </div>
    );
  }

  if (!user) return <Navigate to="/login" replace />;

  if (requiredRole && profile && profile.role !== requiredRole) {
    return <Navigate to={profile.role === 'doctor' ? '/doctor' : '/patient'} replace />;
  }

  return children;
}

export default function App() {
  return (
    <Routes>
      {/* Public */}
      <Route path="/" element={<Landing />} />
      <Route path="/login" element={<Login />} />
      <Route path="/signup" element={<Signup />} />
      <Route path="/auth/callback" element={<AuthCallback />} />
      <Route path="/auth/reset" element={<ResetPassword />} />

      {/* Patient */}
      <Route path="/patient" element={<ProtectedRoute requiredRole="patient"><PatientLayout /></ProtectedRoute>}>
        <Route index element={<PatientDashboard />} />
        <Route path="vitals" element={<PatientVitals />} />
        <Route path="exercise" element={<PatientExercise />} />
        <Route path="medication" element={<PatientMedication />} />
        <Route path="records" element={<PatientRecords />} />
        <Route path="chat" element={<AIChat />} />
        <Route path="profile" element={<Profile />} />
      </Route>

      {/* Doctor */}
      <Route path="/doctor" element={<ProtectedRoute requiredRole="doctor"><DoctorLayout /></ProtectedRoute>}>
        <Route index element={<DoctorDashboard />} />
        <Route path="patients" element={<DoctorPatients />} />
        <Route path="exercise-plans" element={<DoctorExercisePlan />} />
        <Route path="test-plans" element={<DoctorTestPlan />} />
        <Route path="consultations" element={<DoctorConsultations />} />
        <Route path="medications" element={<DoctorMedications />} />
        <Route path="chat" element={<AIChat />} />
        <Route path="profile" element={<Profile />} />
      </Route>

      {/* Fallback */}
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
