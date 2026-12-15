// shmsw-admin-auth — username + password accounts for the admin page. verify_jwt=false: authenticates the caller itself.
// Actions: status | bootstrap (first owner, needs the setup code) | signup | login | update (needs a session + current password)
// Passwords are handled by Supabase Auth only; nothing sensitive is logged or stored here.
import { createClient } from "jsr:@supabase/supabase-js@2";

const URL_ = Deno.env.get("SUPABASE_URL")!;
const admin = createClient(URL_, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
const anon = () => createClient(URL_, Deno.env.get("SUPABASE_ANON_KEY")!, { auth: { persistSession: false, autoRefreshToken: false } });
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, content-type, apikey", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { ...CORS, "Content-Type": "application/json" } });
const err = (code: string, message: string, status = 400) => json({ error: { code, message } }, status);

const USERNAME = /^[A-Za-z0-9_؀-ۿ]{2,30}$/;
const okPass = (p: unknown): p is string => typeof p === "string" && p.length >= 8 && p.length <= 72;
const clean = (v: unknown) => (typeof v === "string" ? v.trim() : "");

async function tooMany(key: string, max: number, minutes: number) {
  const since = new Date(Date.now() - minutes * 60000).toISOString();
  const { count } = await admin.from("admin_login_attempts").select("id", { count: "exact", head: true }).eq("key", key).gte("at", since);
  return (count ?? 0) >= max;
}
const note = (key: string) => admin.from("admin_login_attempts").insert({ key });
const forget = (key: string) => admin.from("admin_login_attempts").delete().eq("key", key);

async function findByUsername(username: string) {
  const { data } = await admin.from("profiles").select("id, username, is_banned").ilike("username", username.replace(/[\\%_]/g, (c) => "\\" + c)).limit(1);
  return data?.[0] ?? null;
}
async function emailOf(id: string) {
  const { data } = await admin.auth.admin.getUserById(id);
  return data?.user?.email ?? null;
}
async function ownerRow() {
  const { data } = await admin.from("profiles").select("id").eq("role", "owner").limit(1);
  return data?.[0]?.id as string | undefined;
}
async function ownerHasPassword() {
  const id = await ownerRow();
  if (!id) return false;
  const { data } = await admin.auth.admin.getUserById(id);
  return data?.user?.app_metadata?.shmsw_pw === true;
}
function safeEq(a: string, b: string) {
  const x = new TextEncoder().encode(a), y = new TextEncoder().encode(b);
  let d = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) d |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return d === 0;
}
async function sessionFor(email: string, password: string) {
  const { data, error } = await anon().auth.signInWithPassword({ email, password });
  if (error || !data.session) return null;
  return { access_token: data.session.access_token, refresh_token: data.session.refresh_token };
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
  if (req.method !== "POST") return err("bad_request", "POST only", 405);
  try {
    const ip = (req.headers.get("x-forwarded-for") ?? "").split(",")[0].trim() || "unknown";
    const b = await req.json().catch(() => null) as Record<string, unknown> | null;
    const action = clean(b?.action);
    await admin.from("admin_login_attempts").delete().lt("at", new Date(Date.now() - 86400000).toISOString());

    if (action === "status") return json({ needs_setup: !(await ownerHasPassword()) });

    if (action === "login") {
      const username = clean(b?.username), password = typeof b?.password === "string" ? b.password : "";
      if (!username || !password) return err("bad_request", "اكتب اسم المستخدم وكلمة المرور");
      const k1 = "login:" + username.toLowerCase(), k2 = "loginip:" + ip;
      if (await tooMany(k1, 8, 10) || await tooMany(k2, 30, 10)) return err("rate_limited", "محاولات كثيرة، جرّب بعد 10 دقائق", 429);
      const p = USERNAME.test(username) ? await findByUsername(username) : null;
      const email = p ? await emailOf(p.id) : null;
      const s = email ? await sessionFor(email, password) : null;
      if (!s) { await note(k1); await note(k2); return err("bad_credentials", "اسم المستخدم أو كلمة المرور غير صحيحة", 401); }
      await forget(k1);
      return json({ session: s });
    }

    if (action === "signup") {
      const username = clean(b?.username), password = b?.password;
      if (!USERNAME.test(username)) return err("bad_username", "اسم المستخدم من 2 إلى 30 حرفاً: حروف وأرقام وشرطة سفلية فقط");
      if (!okPass(password)) return err("weak_password", "كلمة المرور من 8 إلى 72 حرفاً");
      if (password.toLowerCase() === username.toLowerCase()) return err("weak_password", "كلمة المرور لا تطابق اسم المستخدم");
      if (await tooMany("signup:" + ip, 5, 60)) return err("rate_limited", "حاولت إنشاء حسابات كثيرة، جرّب لاحقاً", 429);
      await note("signup:" + ip);
      if (await findByUsername(username)) return err("username_taken", "اسم المستخدم مستخدم، اختر غيره", 409);
      const email = `u${crypto.randomUUID().replace(/-/g, "").slice(0, 16)}@pw.shmsw.invalid`;
      const { data, error } = await admin.auth.admin.createUser({ email, password, email_confirm: true, app_metadata: { shmsw_pw: true }, user_metadata: { username } });
      if (error || !data.user) { console.error("signup failed", error?.message); return err("server_error", "تعذّر إنشاء الحساب الآن", 500); }
      const s = await sessionFor(email, password);
      return s ? json({ session: s }) : err("server_error", "أُنشئ الحساب لكن تعذّر الدخول، جرّب تسجيل الدخول", 500);
    }

    if (action === "bootstrap") {
      const code = Deno.env.get("SHMSW_SETUP_CODE") ?? "";
      if (!code) return err("setup_disabled", "رمز الإعداد غير مضبوط على الخادم", 403);
      if (await ownerHasPassword()) return err("already_setup", "حساب المالك جاهز بالفعل، سجّل الدخول", 409);
      if (await tooMany("bootstrap:" + ip, 5, 60)) return err("rate_limited", "محاولات كثيرة، جرّب لاحقاً", 429);
      const given = typeof b?.setup_code === "string" ? b.setup_code : "";
      if (!safeEq(given, code)) { await note("bootstrap:" + ip); return err("bad_setup_code", "رمز الإعداد غير صحيح", 403); }
      const username = clean(b?.username), password = b?.password;
      if (!USERNAME.test(username)) return err("bad_username", "اسم المستخدم من 2 إلى 30 حرفاً: حروف وأرقام وشرطة سفلية فقط");
      if (!okPass(password)) return err("weak_password", "كلمة المرور من 8 إلى 72 حرفاً");
      const id = await ownerRow();
      if (!id) return err("no_owner", "لا يوجد حساب مالك في المشروع", 500);
      const clash = await findByUsername(username);
      if (clash && clash.id !== id) return err("username_taken", "اسم المستخدم مستخدم، اختر غيره", 409);
      const { data: cur } = await admin.auth.admin.getUserById(id);
      const email = cur?.user?.email;
      if (!email) return err("server_error", "حساب المالك بلا بريد", 500);
      const { error: ue } = await admin.auth.admin.updateUserById(id, { password, app_metadata: { ...(cur!.user!.app_metadata ?? {}), shmsw_pw: true } });
      if (ue) { console.error("bootstrap failed", ue.message); return err("server_error", "تعذّر ضبط الحساب", 500); }
      await admin.from("profiles").update({ username }).eq("id", id);
      const s = await sessionFor(email, password);
      return s ? json({ session: s }) : err("server_error", "ضُبط الحساب، سجّل الدخول الآن", 500);
    }

    if (action === "update") {
      const token = (req.headers.get("authorization") ?? "").replace(/^Bearer\s+/i, "");
      const { data: u, error: ue } = token ? await admin.auth.getUser(token) : { data: null, error: true };
      if (ue || !u?.user) return err("unauthorized", "سجّل الدخول أولاً", 401);
      const uid = u.user.id;
      if (await tooMany("update:" + uid, 8, 10)) return err("rate_limited", "محاولات كثيرة، جرّب بعد قليل", 429);
      const current = typeof b?.current_password === "string" ? b.current_password : "";
      const newName = clean(b?.new_username), newPass = b?.new_password;
      if (!newName && !newPass) return err("bad_request", "لا يوجد ما يُغيَّر");
      const email = u.user.email;
      if (!email || !current || !(await sessionFor(email, current))) { await note("update:" + uid); return err("bad_credentials", "كلمة المرور الحالية غير صحيحة", 401); }
      if (newName) {
        if (!USERNAME.test(newName)) return err("bad_username", "اسم المستخدم من 2 إلى 30 حرفاً: حروف وأرقام وشرطة سفلية فقط");
        const clash = await findByUsername(newName);
        if (clash && clash.id !== uid) return err("username_taken", "اسم المستخدم مستخدم، اختر غيره", 409);
      }
      if (newPass !== undefined && newPass !== "" && !okPass(newPass)) return err("weak_password", "كلمة المرور الجديدة من 8 إلى 72 حرفاً");
      if (newName) { const { error } = await admin.from("profiles").update({ username: newName }).eq("id", uid); if (error) return err("username_taken", "اسم المستخدم مستخدم، اختر غيره", 409); }
      if (typeof newPass === "string" && newPass) {
        const { error } = await admin.auth.admin.updateUserById(uid, { password: newPass, app_metadata: { ...(u.user.app_metadata ?? {}), shmsw_pw: true } });
        if (error) { console.error("password update failed", error.message); return err("server_error", "تعذّر تغيير كلمة المرور", 500); }
      }
      return json({ ok: true });
    }

    return err("bad_request", "إجراء غير معروف");
  } catch (e) {
    console.error("admin-auth error:", (e as Error).message);
    return err("server_error", "خطأ داخلي", 500);
  }
});
