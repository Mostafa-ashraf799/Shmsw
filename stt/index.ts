// shmsw-stt — speech-to-text through the admin-configured model whose slug is "stt": Google Gemini (free AI Studio key), Google Cloud, OpenRouter, or any OpenAI-compatible /audio/transcriptions server.
import { createClient } from "npm:@supabase/supabase-js@2";

const MAX_AUDIO_BYTES = 4 * 1024 * 1024;
const cors = { "access-control-allow-origin": "*", "access-control-allow-headers": "authorization, content-type, apikey, x-client-info", "access-control-allow-methods": "POST, OPTIONS" };
const json = (s: number, b: unknown) => new Response(JSON.stringify(b), { status: s, headers: { ...cors, "content-type": "application/json; charset=utf-8" } });
const fail = (s: number, code: string, message: string) => json(s, { error: { code, message } });
const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false, autoRefreshToken: false } });

// A readable reason for the person who set the model up (the status code is what the provider really said).
const why = (st: number) => st === 402 ? "رصيد حساب مزود الصوت غير كافٍ (402). أضف رصيداً أو بدّل نموذج stt من لوحة الأدمن"
  : st === 401 || st === 403 ? `مفتاح مزود الصوت مرفوض (${st})`
  : st === 404 ? "اسم نموذج تحويل الصوت غير موجود عند المزود (404)"
  : st === 429 ? "مزود الصوت مشغول أو تجاوزت حدّه (429)" : `مزود تحويل الصوت رجّع خطأ (HTTP ${st})`;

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

  // the primary model is slug "stt"; when it fails at the provider (or is missing), the optional backup "stt2" is tried
  const attempt = async (slug: string): Promise<Response> => {
  const { data: prep, error: pe } = await admin.rpc("gateway_prepare", { p_user_id: uid, p_slug: slug });
  if (pe || !prep) { console.error("stt prepare failed", pe?.message); return fail(500, "internal", "حصل خطأ داخلي"); }
  if (!prep.ok) return fail(prep.code === "model_not_found" ? 404 : 429, prep.code === "model_not_found" ? "stt_not_configured" : prep.code, prep.code === "model_not_found" ? "لم يُضبط نموذج تحويل الصوت (الاسم المختصر stt) في لوحة الأدمن" : prep.message);

  const m = prep.model;
  const base = String(m.base_url ?? "").replace(/\/+$/, "");
  if (!/^https:\/\//i.test(base)) return fail(500, "internal", "عنوان المزود غير صالح");
  const started = Date.now();
  const log = (row: Record<string, unknown>) => admin.from("usage_logs").insert({ user_id: uid, model_id: m.id, model_slug: m.slug, model_name: m.display_name, latency_ms: Date.now() - started, input_tokens: 0, output_tokens: 0, ...row }).then(({ error }) => { if (error) console.error("usage log failed", error.message); });
  const host = new URL(base).hostname;
  const gemini = host === "generativelanguage.googleapis.com";           // Gemini generateContent with the audio inline (works with a free AI Studio key)
  const google = !gemini && /(^|\.)googleapis\.com$/i.test(host);          // Google Cloud Speech-to-Text
  const openrouter = host === "openrouter.ai";                              // JSON body with input_audio instead of multipart
  const gLang = !lang ? "ar-EG" : lang === "ar" ? "ar-EG" : lang === "en" ? "en-US" : lang;

  let res: Response;
  try {
    if (gemini) {
      const prompt = `Transcribe this audio exactly as spoken${lang === "en" ? " in English" : " (Arabic, Egyptian dialect is common; keep English words as they are)"}. Output only the transcript text, with no comments, no quotes and no translation. If there is no speech, output nothing.`;
      res = await fetch(`${base}/v1beta/models/${encodeURIComponent(m.model_id)}:generateContent`, { method: "POST", headers: { "x-goog-api-key": m.api_key, "content-type": "application/json" },
        body: JSON.stringify({ contents: [{ role: "user", parts: [{ text: prompt }, { inlineData: { mimeType: mime, data: b64 } }] }], generationConfig: { temperature: 0, maxOutputTokens: 1024 } }), signal: AbortSignal.timeout(60_000) });
    } else if (google) {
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
  if (!res.ok) {
    // the provider's own error text (never the audio or the key) goes to the usage log so the admin can see why
    const detail = text.replace(m.api_key, "[redacted]").replace(/\s+/g, " ").slice(0, 160);
    await log({ status: "error", error: `HTTP ${res.status}: ${detail}` });
    return fail(502, "provider_error", why(res.status));
  }
  let out = "";
  try {
    const j = JSON.parse(text);
    out = gemini ? String((j?.candidates?.[0]?.content?.parts ?? []).filter((p: any) => typeof p?.text === "string" && !p?.thought).map((p: any) => p.text).join("")).trim()
      : google ? String((j?.results ?? []).map((r: any) => r?.alternatives?.[0]?.transcript ?? "").join(" ")).trim() : String(j?.text ?? "").trim();
  } catch { await log({ status: "error", error: "unparseable" }); return fail(502, "provider_error", "رد غير مفهوم"); }
  await log({ status: "ok" });
  return json(200, { text: out.slice(0, 2000) });
  };
  const r1 = await attempt("stt");
  if (r1.status !== 502 && r1.status !== 404) return r1;
  const r2 = await attempt("stt2");
  return r2.status === 200 ? r2 : r1;
});
