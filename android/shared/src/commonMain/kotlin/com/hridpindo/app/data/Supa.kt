package com.hridpindo.app.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds

/**
 * Single Supabase client for the whole app, pointed at the SAME backend as the web app.
 *
 * Now that this lives in the KMP :shared module it cannot read the host app's
 * BuildConfig, so the URL + anon key are INJECTED once at process start:
 * Android calls [init] from HpApp.onCreate (values from local.properties →
 * BuildConfig); iOS calls it from the SwiftUI App init (values from
 * Supabase.plist). The anon key is public by design — RLS enforces access.
 *
 * The Auth scheme/host configure the deep-link redirect (hridpindo://login)
 * used to complete OAuth (Google) sign-in on BOTH platforms; Functions is
 * installed so the apps can call Edge Functions (e.g. gemini-chat) with the
 * JWT attached.
 */
object Supa {
    @Volatile private var url: String = ""
    @Volatile private var anonKey: String = ""

    fun init(supabaseUrl: String, supabaseAnonKey: String) {
        url = supabaseUrl
        anonKey = supabaseAnonKey
    }

    val client: SupabaseClient by lazy {
        check(url.isNotBlank() && anonKey.isNotBlank()) {
            "Supa.init(url, anonKey) must be called at app startup before the client is used."
        }
        createSupabaseClient(
            supabaseUrl = url,
            supabaseKey = anonKey,
        ) {
            install(Auth) {
                scheme = "hridpindo"
                host = "login"
            }
            install(Postgrest)
            install(Realtime)
            install(Storage)
            install(Functions)

            // supabase-kt defaults this to 10 seconds, which is fine for a table
            // read and far too short for the AI chat: that Edge Function runs a
            // multi-round tool loop and the model now thinks before answering,
            // so a normal reply can take longer than ten seconds and the patient
            // saw "request timeout" for a request that was working. Raised to a
            // value that covers a slow reply without leaving an ordinary query
            // hanging for a minute; the chat then extends it further per-call.
            // Setting this is also what installs Ktor's HttpTimeout, which is
            // what lets the chat call raise its own ceiling per-request.
            requestTimeout = 30.seconds
        }
    }
}
