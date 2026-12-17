// shmsw-stt — speech-to-text fallback for phones without a system recognizer (e.g. no Google speech service).
// The app sends a short recording; this calls an OpenAI-compatible /audio/transcriptions endpoint (Whisper on OpenAI, Groq, ...)
// using the admin-configured model whose slug is "stt". Keys never reach the phone. Audio is not stored; only a usage row (numbers).
import { createClient } from "npm:@supabase/supabase-js@2";

const MAX_AUDIO_BYTES = 4 * 1024 * 1024;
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
  const b64 = typeof b?.audio_b64 === "string" ? b.audio_b64 : "";
  if (!b64 || b64.length > MAX_AUDIO_BYTES * 1.4) return fail(413, "too_large", "التسجيل فارغ أو طويل");
  const mime = typeof b?.mime === "string" && /^audio\/[a-z0-9.+-]+$/i.test(b.mime) ? b.mime : "audio/wav";
  const lang = typeof b?.lang === "string" && /^[a-z]{2,3}$/i.test(b.lang) ? b.lang.toLowerCase() : null;
  let bytes: Uint8Array;
  try { bytes = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0)); } catch { return fail(400, "bad_request", "صوت غير صالح"); }
  if (bytes.length > MAX_AUDIO_BYTES) return fail(413, "too_large", "التسجيل أطول من الحد");

  const { data: prep, error: pe } = await admin.rpc("gateway_prepare", { p_user_id: uid, p_slug: "stt" });
  if (pe || !prep) { console.error("stt prepare failed", pe?.message); return fail(500, "internal", "حصل خطأ داخلي"); }
  if (!prep.ok) return fail(prep.code === "model_not_found" ? 404 : 429, prep.code === "model_not_found" ? "stt_not_configured" : prep.code, prep.code === "model_not_found" ? "لم يُضبط نموذج تحويل الصوت (الاسم المختصر stt) في لوحة الأدمن" : prep.message);

  const m = prep.model;
  const base = String(m.base_url ?? "").replace(/\/+$/, "");
  if (!/^https:\/\//i.test(base)) return fail(500, "internal", "عنوان المزود غير صالح");
  const started = Date.now();
  const log = (row: Record<string, unknown>) => admin.from("usage_logs").insert({ user_id: uid, model_id: m.id, model_slug: m.slug, model_name: m.display_name, latency_ms: Date.now() - started, input_tokens: 0, output_tokens: 0, ...row }).then(({ error }) => { if (error) console.error("usage log failed", error.message); });
  // Google Cloud Speech-to-Text when the model's base URL is speech.googleapis.com; otherwise an OpenAI-compatible /audio/transcriptions server.
  const google = /(^|\.)googleapis\.com$/i.test(new URL(base).hostname);
  const openrouter = new URL(base).hostname === "openrouter.ai";   // JSON body with input_audio instead of multipart
  const gLang = !lang ? "ar-EG" : lang === "ar" ? "ar-EG" : lang === "en" ? "en-US" : lang;

  let res: Response;
  try {
    if (google) {
      res = await fetch(`${base}/v1/speech:recognize`, { method: "POST", headers: { "x-goog-api-key": m.api_key, "content-type": "application/json" },
        body: JSON.stringify({ config: { languageCode: gLang, enableAutomaticPunctuation: true }, audio: { content: b64 } }), signal: AbortSignal.timeout(60_000) });
    } else if (openrouter) {
      res = await fetch(`${base}/audio/transcriptions`, { method: "POST", headers: { Authorization: `Bearer ${m.api_key}`, "content-type": "application/json" },
        body: JSON.stringify({ model: m.model_id, input_audio: { data: b64, format: mime.includes("wav") ? "wav" : "m4a" }, ...(lang ? { language: lang } : {}) }), signal: AbortSignal.timeout(60_000) });
    } else {
      const form = new FormData();
      form.append("file", new Blob([bytes], { type: mime }), mime.includes("wav") ? "audio.wav" : "audio.m4a");
      form.append("model", m.model_id);
      form.append("response_format", "json");
      if (lang) form.append("language", lang);
      res = await fetch(`${base}/audio/transcriptions`, { method: "POST", headers: { Authorization: `Bearer ${m.api_key}` }, body: form, signal: AbortSignal.timeout(60_000) });
    }
  } catch { await log({ status: "error", error: "network" }); return fail(502, "provider_unreachable", "تعذّر الوصول إلى مزود تحويل الصوت"); }
  const text = await res.text();
  if (!res.ok) { await log({ status: "error", error: `HTTP ${res.status}` }); return fail(502, "provider_error", "مزود تحويل الصوت رجّع خطأ"); }
  let out = "";
  try {
    const j = JSON.parse(text);
    out = google ? String((j?.results ?? []).map((r: any) => r?.alternatives?.[0]?.transcript ?? "").join(" ")).trim() : String(j?.text ?? "").trim();
  } catch { await log({ status: "error", error: "unparseable" }); return fail(502, "provider_error", "رد غير مفهوم"); }
  await log({ status: "ok" });
  return json(200, { text: out.slice(0, 2000) });
});
