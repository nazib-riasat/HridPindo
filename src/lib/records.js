import { supabase } from './supabase';

/* Medical-records storage access (private bucket, IMPROVEMENTS A1).
   Going forward medical_records.file_url stores the STORAGE PATH
   (`<patientId>/<ts>-<name>`); legacy rows hold the old full public URL.
   Every view mints a short-lived signed URL — nothing is publicly readable. */

const BUCKET = 'medical-reports';

/** Storage path from either a bare path or a legacy public/signed URL. */
export function recordPath(fileUrl) {
  if (!fileUrl) return null;
  const s = String(fileUrl);
  const m = s.match(/\/object\/(?:public|sign|authenticated)\/medical-reports\/([^?]+)/);
  if (m) return decodeURIComponent(m[1]);
  if (/^https?:\/\//.test(s)) return null; // foreign URL — not ours to sign
  return s;
}

/** Short-lived signed URL for viewing/downloading a record (default 1 h). */
export async function signedRecordUrl(fileUrl, expiresIn = 3600) {
  const path = recordPath(fileUrl);
  if (!path) return /^https?:\/\//.test(String(fileUrl)) ? fileUrl : null;
  const { data, error } = await supabase.storage.from(BUCKET).createSignedUrl(path, expiresIn);
  if (error) throw error;
  return data.signedUrl;
}
