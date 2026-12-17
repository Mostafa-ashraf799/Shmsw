// shmsw-tts — text-to-speech fallback for phones with no system TTS engine.
// Calls an OpenAI-compatible /audio/speech endpoint (OpenAI, or a self-hosted open-source server such as Kokoro / openedai-speech / Piper wrappers)
// using the admin-configured model whose slug is "tts". Keys never reach the phone. Text is not stored; only a usage row (numbers).
import { createClient } from "npm:@supabase/supabase-js@2";
import { encodeBase64 } from "jsr:@std/encoding@1/base64";

const MAX_TEXT = 1000;
const MAX_AUDIO_BYTES = 3 * 1024 * 1024;
const cors = { "access-control-allow-origin": "*", "access-control-allow-headers": "authorization, content-type, apikey, x-client-info", "access-control-allow-methods": "POST, OPTIONS" };
const json = (s: number, b: unknown) => new Response(JSON.stringify(b), { status: s, headers: { ...cors, "content-type": "application/json; charset=utf-8" } });
const fail = (s: number, code: string, message: string) => json(s, { error: { code, message } });
const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false, autoRefreshToken: false } });

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
  if (req.method !== "POST") return fail(405, "method_not_allowed", "POST only");
  const token = (req.headers.get("authorization") ?? "").replace(/^Bearer\s+/i, "").trim();
  if (!token) return fail(401, "unauthorized", "سجّل الدخول أولاً");
  const { data: u, error: ue } = await admin.auth.getUser(token);
  if (ue || !u?.user) return fail(401, "unauthorized", "الجلسة غير صالحة");
  const uid = u.user.id;

  let b: any;
  try { b = await req.json(); } catch { return fail(400, "bad_request", "JSON غير صالح"); }
  const text = typeof b?.text === "string" ? b.text.trim() : "";
  if (!text || text.length > MAX_TEXT) return fail(413, "too_large", "النص فارغ أو أطول من 1000 حرف");
  const voice = typeof b?.voice === "string" && /^[A-Za-z0-9_.:-]{1,40}$/.test(b.voice) ? b.voice : "alloy";

  const { data: prep, error: pe } = await admin.rpc("gateway_prepare", { p_user_id: uid, p_slug: "tts" });
  if (pe || !prep) { console.error("tts prepare failed", pe?.message); return fail(500, "internal", "حصل خطأ داخلي"); }
  if (!prep.ok) return fail(prep.code === "model_not_found" ? 404 : 429, prep.code === "model_not_found" ? "tts_not_configured" : prep.code, prep.code === "model_not_found" ? "لم يُضبط نموذج تحويل النص إلى صوت (الاسم المختصر tts) في لوحة الأدمن" : prep.message);

  const m = prep.model;
  const base = String(m.base_url ?? "").replace(/\/+$/, "");
  if (!/^https:\/\//i.test(base)) return fail(500, "internal", "عنوان المزود غير صالح");
  const started = Date.now();
  const log = (row: Record<string, unknown>) => admin.from("usage_logs").insert({ user_id: uid, model_id: m.id, model_slug: m.slug, model_name: m.display_name, latency_ms: Date.now() - started, input_tokens: 0, output_tokens: 0, ...row }).then(({ error }) => { if (error) console.error("usage log failed", error.message); });

  // Google Cloud Text-to-Speech when the base URL is texttospeech.googleapis.com (the model id is the voice, e.g. ar-XA-Wavenet-A);
  // otherwise an OpenAI-compatible /audio/speech server.
  const google = /(^|\.)googleapis\.com$/i.test(new URL(base).hostname);
  // model id may carry a voice after "|" (e.g. "openai/gpt-4o-mini-tts|alloy"); OpenRouter voices are provider-specific, so none is sent unless given
  const [mid, mvoice] = String(m.model_id).split("|");
  const openrouter = new URL(base).hostname === "openrouter.ai";
  let res: Response;
  try {
    if (google) {
      const vname = /^[a-z]{2,3}-[A-Za-z0-9]{2,4}-[A-Za-z0-9-]{1,30}$/.test(m.model_id) ? m.model_id : "ar-XA-Wavenet-A";
      res = await fetch(`${base}/v1/text:synthesize`, { method: "POST", headers: { "x-goog-api-key": m.api_key, "content-type": "application/json" },
        body: JSON.stringify({ input: { text }, voice: { languageCode: vname.split("-").slice(0, 2).join("-"), name: vname }, audioConfig: { audioEncoding: "MP3" } }), signal: AbortSignal.timeout(60_000) });
    } else {
      res = await fetch(`${base}/audio/speech`, { method: "POST", headers: { Authorization: `Bearer ${m.api_key}`, "content-type": "application/json" },
        body: JSON.stringify({ model: mid, input: text, response_format: "mp3", ...(mvoice ? { voice: mvoice } : openrouter ? {} : { voice }) }), signal: AbortSignal.timeout(60_000) });
    }
  } catch { await log({ status: "error", error: "network" }); return fail(502, "provider_unreachable", "تعذّر الوصول إلى مزود النطق"); }
  if (!res.ok) { await res.body?.cancel(); await log({ status: "error", error: `HTTP ${res.status}` }); return fail(502, "provider_error", "مزود النطق رجّع خطأ"); }
  let bytes: Uint8Array;
  if (google) {
    try { bytes = Uint8Array.from(atob(String((await res.json())?.audioContent ?? "")), (c) => c.charCodeAt(0)); } catch { await log({ status: "error", error: "unparseable" }); return fail(502, "provider_error", "رد غير مفهوم"); }
  } else bytes = new Uint8Array(await res.arrayBuffer());
  if (bytes.length === 0 || bytes.length > MAX_AUDIO_BYTES) { await log({ status: "error", error: "bad_audio_size" }); return fail(502, "provider_error", "الصوت الراجع غير صالح"); }
  await log({ status: "ok" });
  return json(200, { audio_b64: encodeBase64(bytes), mime: "audio/mpeg" });
});
