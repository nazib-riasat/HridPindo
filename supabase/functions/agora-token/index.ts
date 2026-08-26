// supabase/functions/agora-token/index.ts                                                                                          
  import { RtcTokenBuilder, RtcRole } from 'npm:agora-token@2.0.5'
  import { createClient } from 'npm:@supabase/supabase-js@2'                                                                          
   
  const APP_ID = Deno.env.get('AGORA_APP_ID')!                                                                                        
  const APP_CERT = Deno.env.get('AGORA_APP_CERTIFICATE')!   
  const TTL_SECONDS = 60 * 60 // 1 hour                                                                                               
                                                            
  const corsHeaders = {                                                                                                               
    'Access-Control-Allow-Origin': '*',                     
    'Access-Control-Allow-Headers': 'authorization, x-client-info, apikey, content-type',                                             
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',                                                                             
  }
                                                                                                                                      
  Deno.serve(async (req) => {                               
    if (req.method === 'OPTIONS') return new Response('ok', { headers: corsHeaders })
                                                                                                                                      
    try {
      // 1. Require a logged-in Supabase user                                                                                         
      const authHeader = req.headers.get('Authorization')                                                                             
      if (!authHeader) return json({ error: 'Missing auth' }, 401)
                                                                                                                                      
      const supabase = createClient(                        
        Deno.env.get('SUPABASE_URL')!,                                                                                                
        Deno.env.get('SUPABASE_ANON_KEY')!,                                                                                           
        { global: { headers: { Authorization: authHeader } } },
      )                                                                                                                               
      const { data: { user } } = await supabase.auth.getUser()                                                                        
      if (!user) return json({ error: 'Not authenticated' }, 401)
                                                                                                                                      
      // 2. Parse channel + uid from query string                                                                                     
      const url = new URL(req.url)
      const channel = url.searchParams.get('channel')                                                                                 
      const uidStr = url.searchParams.get('uid') ?? '0'     
      if (!channel) return json({ error: 'channel required' }, 400)                                                                   
      const uid = parseInt(uidStr, 10) || 0                                                                                           
                                                                                                                                      
      // 3. Verify the caller is a participant. Channel format is `consult-<id>` —
      //    anything else is REJECTED outright (previously non-matching channel
      //    names were signed unchecked, letting any logged-in user mint tokens
      //    for arbitrary rooms on our Agora minutes).
      const match = channel.match(/^consult-(\d+)$/)
      if (!match) return json({ error: 'Invalid channel' }, 400)

      const consultId = parseInt(match[1], 10)
      // Look the caller up by auth_id (stable), not email (mutable).
      const { data: me } = await supabase
        .from('users').select('id').eq('auth_id', user.id).maybeSingle()
      const { data: c } = await supabase
        .from('consultations')
        .select('id, patient_id, doctor_id')
        .eq('id', consultId)
        .maybeSingle()
      if (!c || !me || (me.id !== c.patient_id && me.id !== c.doctor_id)) {
        return json({ error: 'Not a participant of this consultation' }, 403)
      }
                                                                                                                                      
      // 4. Sign the token                                  
      const now = Math.floor(Date.now() / 1000)
      const expireAt = now + TTL_SECONDS                                                                                              
      const token = RtcTokenBuilder.buildTokenWithUid(
        APP_ID,                                                                                                                       
        APP_CERT,                                           
        channel,                                                                                                                      
        uid,                                                
        RtcRole.PUBLISHER,
        expireAt,
        expireAt,
      )                                                                                                                               
   
      return json({ token, appId: APP_ID, channel, uid, expiresAt: expireAt })                                                        
    } catch (e) {                                           
      return json({ error: e?.message || 'server error' }, 500)                                                                       
    }
  })                                                                                                                                  
                                                            
  function json(body: unknown, status = 200) {                                                                                        
    return new Response(JSON.stringify(body), {
      status,                                                                                                                         
      headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    })                                                                                                                                
  }