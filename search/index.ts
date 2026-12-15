// shmsw-search — quick web search for the assistant (Tavily). verify_jwt=false: authenticates the caller itself.
// The search key never leaves the server. Queries are not stored or logged; only a per-user daily counter is kept.
import { createClient } from "jsr:@supabase/supabase-js@2";

const admin = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, content-type, apikey", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { ...CORS, "Content-Type": "application/json" } });
const err = (code: string, message: string, status = 400) => json({ error: { code, message } }, status);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
  if (req.method !== "POST") return err("bad_request", "POST only", 405);
  try {
    const token = (req.headers.get("authorization") ?? "").replace(/^Bearer\s+/i, "");
    const { data: u, error: ue } = token ? await admin.auth.getUser(token) : { data: null, error: true };
    if (ue || !u?.user) return err("unauthorized", "سجّل الدخول أولًا", 401);

    const b = await req.json().catch(() => null) as { query?: unknown; max_results?: unknown } | null;
    const query = typeof b?.query === "string" ? b.query.trim() : "";
    if (query.length < 2 || query.length > 400) return err("bad_request", "نص البحث غير صالح (2 إلى 400 حرف)");

    const { data: prep, error: pe } = await admin.rpc("search_prepare", { p_user_id: u.user.id });
    if (pe || !prep) return err("server_error", "خطأ داخلي", 500);
    if (!prep.ok) return err(prep.code, prep.message, prep.code === "search_limit" ? 429 : 403);

    const max = Math.min(Number(b?.max_results) || prep.max_results, prep.max_results);
    const res = await fetch("https://api.tavily.com/search", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: `Bearer ${prep.api_key}` },
      body: JSON.stringify({ query, max_results: max, search_depth: "basic", include_answer: true }),
      signal: AbortSignal.timeout(20000),
    });
    if (!res.ok) {
      console.error("tavily status", res.status);   // status only
      return err("search_failed", res.status === 401 || res.status === 403 ? "مفتاح البحث غير صالح" : "تعذّر البحث الآن", 502);
    }
    const j = await res.json();
    const results = (Array.isArray(j.results) ? j.results : []).slice(0, max).map((r: any) => ({
      title: String(r.title ?? "").slice(0, 200), url: String(r.url ?? "").slice(0, 500), content: String(r.content ?? "").slice(0, 600),
    }));
    return json({ answer: typeof j.answer === "string" ? j.answer.slice(0, 1200) : null, results, usage: { used: prep.used, limit: prep.limit } });
  } catch (e) {
    console.error("search error:", (e as Error).message);
    return err("server_error", "خطأ داخلي", 500);
  }
});
