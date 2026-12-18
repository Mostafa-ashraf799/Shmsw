// shmsw-link-login — signs a user into shmsw code with the serial number + link password shown in the app (Linked devices page).
// verify_jwt=false: authenticates the caller itself. Nothing sensitive is logged.
import { createClient } from "jsr:@supabase/supabase-js@2";

const URL_ = Deno.env.get("SUPABASE_URL")!;
const admin = createClient(URL_, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
const anon = () => createClient(URL_, Deno.env.get("SUPABASE_ANON_KEY")!, { auth: { persistSession: false, autoRefreshToken: false } });
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, content-type, apikey", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { ...CORS, "Content-Type": "application/json" } });
const err = (code: string, message: string, status = 400) => json({ error: { code, message } }, status);

async function tooMany(key: string, max: number, minutes: number) {
  const since = new Date(Date.now() - minutes * 60000).toISOString();
  const { count } = await admin.from("admin_login_attempts").select("id", { count: "exact", head: true }).eq("key", key).gte("at", since);
  return (count ?? 0) >= max;
}
const note = (key: string) => admin.from("admin_login_attempts").insert({ key });

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
  if (req.method !== "POST") return err("bad_request", "POST only", 405);
  try {
    const ip = (req.headers.get("x-forwarded-for") ?? "").split(",")[0].trim() || "unknown";
    const b = await req.json().catch(() => null) as Record<string, unknown> | null;
    const serial = String(b?.serial ?? "").replace(/\D/g, "");
    const secret = String(b?.secret ?? "").replace(/[\s-]/g, "").toUpperCase();
    if (serial.length !== 12 || secret.length !== 16) return err("bad_credentials", "الرقم التسلسلي أو كلمة السر غير صحيحة", 401);
    const k1 = "link:" + ip, k2 = "link-serial:" + serial;
    if (await tooMany(k1, 20, 10) || await tooMany(k2, 6, 10)) return err("rate_limited", "محاولات كثيرة، جرّب بعد 10 دقائق", 429);
    const { data: uid } = await admin.rpc("verify_link", { p_serial: serial, p_secret: secret });
    if (!uid) { await note(k1); await note(k2); return err("bad_credentials", "الرقم التسلسلي أو كلمة السر غير صحيحة", 401); }
    const { data: u } = await admin.auth.admin.getUserById(uid as string);
    const email = u?.user?.email;
    if (!email) return err("server_error", "الحساب بلا بريد، تعذّر الدخول", 500);
    const { data: lk, error: e1 } = await admin.auth.admin.generateLink({ type: "magiclink", email });
    const hashed = lk?.properties?.hashed_token;
    if (e1 || !hashed) return err("server_error", "تعذّر إنشاء الجلسة", 500);
    const { data: s, error: e2 } = await anon().auth.verifyOtp({ type: "magiclink", token_hash: hashed });
    if (e2 || !s.session) return err("server_error", "تعذّر إنشاء الجلسة", 500);
    return json({ session: { access_token: s.session.access_token, refresh_token: s.session.refresh_token } });
  } catch (_e) {
    return err("server_error", "خطأ في الخادم", 500);
  }
});
