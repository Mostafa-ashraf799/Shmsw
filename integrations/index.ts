// shmsw-integrations — Level-3 (cloud API) integrations.
// verify_jwt=false because /callback is hit by the provider's redirect (no JWT);
// every other route authenticates the caller itself via auth.getUser(token).
// Secrets (client secret, tokens) stay server-side; message/response content is never logged.
import { createClient } from "jsr:@supabase/supabase-js@2";

const URL_ = Deno.env.get("SUPABASE_URL")!;
const admin = createClient(URL_, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
const CALLBACK = `${URL_}/functions/v1/shmsw-integrations/callback`;
const APP_RETURN = "shmsw://integrations";
const MAX_BODY = 200_000;

const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, content-type, apikey", "Access-Control-Allow-Methods": "POST, GET, OPTIONS" };
const json = (o: unknown, status = 200) => new Response(JSON.stringify(o), { status, headers: { ...CORS, "Content-Type": "application/json" } });
const err = (code: string, message: string, status = 400) => json({ error: { code, message } }, status);
const back = (q: Record<string, string>) => new Response(null, { status: 302, headers: { Location: `${APP_RETURN}?${new URLSearchParams(q)}` } });

async function userOf(req: Request): Promise<string | null> {
  const t = (req.headers.get("authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!t) return null;
  const { data, error } = await admin.auth.getUser(t);
  return error || !data.user ? null : data.user.id;
}
async function dec(c: string | null): Promise<string | null> {
  if (!c) return null;
  const { data, error } = await admin.rpc("decrypt_user_api_key", { cipher_key: c });
  if (error) throw new Error("decrypt failed");
  return data as string;
}
async function enc(p: string): Promise<string> {
  const { data, error } = await admin.rpc("encrypt_user_api_key", { plain_key: p });
  if (error) throw new Error("encrypt failed");
  return data as string;
}
const rand = () => crypto.randomUUID().replace(/-/g, "") + crypto.randomUUID().replace(/-/g, "");

async function tokenRequest(integ: any, params: Record<string, string>) {
  const secret = await dec(integ.client_secret_encrypted);
  const headers: Record<string, string> = { Accept: "application/json", ...(integ.extra_headers ?? {}) };
  const body = new URLSearchParams(params);
  if (integ.token_auth_style === "basic") headers.Authorization = "Basic " + btoa(`${integ.client_id}:${secret}`);
  else { body.set("client_id", integ.client_id); body.set("client_secret", secret ?? ""); }
  let res: Response;
  if (integ.token_auth_style === "basic") {
    // Notion-style: JSON body
    headers["Content-Type"] = "application/json";
    res = await fetch(integ.token_url, { method: "POST", headers, body: JSON.stringify(Object.fromEntries(body)), signal: AbortSignal.timeout(20000) });
  } else {
    headers["Content-Type"] = "application/x-www-form-urlencoded";
    res = await fetch(integ.token_url, { method: "POST", headers, body, signal: AbortSignal.timeout(20000) });
  }
  const j = await res.json().catch(() => ({}));
  if (!res.ok || !j.access_token) throw new Error("token exchange failed");
  return j as { access_token: string; refresh_token?: string; expires_in?: number; scope?: string; workspace_name?: string };
}

async function accessTokenFor(userId: string, integ: any): Promise<string | null> {
  const { data: c } = await admin.from("user_connections").select("*").eq("user_id", userId).eq("integration_id", integ.id).maybeSingle();
  if (!c) return null;
  const exp = c.expires_at ? new Date(c.expires_at).getTime() : null;
  if (exp && exp < Date.now() + 60_000 && c.refresh_token_encrypted) {
    try {
      const t = await tokenRequest(integ, { grant_type: "refresh_token", refresh_token: (await dec(c.refresh_token_encrypted))! });
      await admin.from("user_connections").update({
        access_token_encrypted: await enc(t.access_token),
        refresh_token_encrypted: t.refresh_token ? await enc(t.refresh_token) : c.refresh_token_encrypted,
        expires_at: t.expires_in ? new Date(Date.now() + t.expires_in * 1000).toISOString() : null,
      }).eq("id", c.id);
      return t.access_token;
    } catch { return null; }
  }
  return await dec(c.access_token_encrypted);
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
  const route = new globalThis.URL(req.url).pathname.split("/").pop();

  try {
    // ---------- public: provider redirect ----------
    if (route === "callback" && req.method === "GET") {
      const q = new globalThis.URL(req.url).searchParams;
      const state = q.get("state"), code = q.get("code");
      if (!state) return back({ error: "bad_state" });
      const { data: st } = await admin.from("oauth_states").select("*").eq("state", state).maybeSingle();
      if (st) await admin.from("oauth_states").delete().eq("state", state); // single use
      if (!st || Date.now() - new Date(st.created_at).getTime() > 15 * 60_000) return back({ error: "expired" });
      const { data: integ } = await admin.from("app_integrations").select("*").eq("id", st.integration_id).single();
      if (!integ || !integ.enabled) return back({ error: "disabled" });
      if (q.get("error") || !code) return back({ error: "denied", slug: integ.slug });
      let t;
      try { t = await tokenRequest(integ, { grant_type: "authorization_code", code, redirect_uri: CALLBACK }); }
      catch { return back({ error: "exchange_failed", slug: integ.slug }); }
      await admin.from("user_connections").upsert({
        user_id: st.user_id, integration_id: integ.id,
        access_token_encrypted: await enc(t.access_token),
        refresh_token_encrypted: t.refresh_token ? await enc(t.refresh_token) : null,
        expires_at: t.expires_in ? new Date(Date.now() + t.expires_in * 1000).toISOString() : null,
        scope: t.scope ?? integ.scopes ?? null, account_label: t.workspace_name ?? null,
      }, { onConflict: "user_id,integration_id" });
      return back({ connected: integ.slug });
    }

    // ---------- authenticated ----------
    const uid = await userOf(req);
    if (!uid) return err("unauthorized", "سجّل الدخول أولًا", 401);
    if (req.method !== "POST") return err("bad_request", "POST only", 405);
    const b = await req.json().catch(() => null) as any;
    if (!b || typeof b.slug !== "string") return err("bad_request", "slug مطلوب");
    const { data: integ } = await admin.from("app_integrations").select("*").eq("slug", b.slug).maybeSingle();
    if (!integ || integ.kind !== "cloud") return err("not_found", "التكامل غير موجود", 404);

    if (route === "disconnect") {
      await admin.from("user_connections").delete().eq("user_id", uid).eq("integration_id", integ.id);
      return json({ ok: true });
    }
    if (!integ.enabled) return err("integration_blocked", "هذا التكامل موقوف من الإدارة", 403);

    if (route === "start") {
      if (!integ.client_id || !integ.client_secret_encrypted || !integ.auth_url || !integ.token_url) return err("not_configured", "التكامل لم يُجهَّز بعد من الإدارة", 409);
      await admin.from("oauth_states").delete().lt("created_at", new Date(Date.now() - 60 * 60_000).toISOString());
      const state = rand();
      await admin.from("oauth_states").insert({ state, user_id: uid, integration_id: integ.id });
      const u = new globalThis.URL(integ.auth_url);
      u.searchParams.set("client_id", integ.client_id);
      u.searchParams.set("redirect_uri", CALLBACK);
      u.searchParams.set("response_type", "code");
      u.searchParams.set("state", state);
      if (integ.scopes) u.searchParams.set("scope", integ.scopes);
      for (const [k, v] of Object.entries(integ.extra_auth_params ?? {})) u.searchParams.set(k, String(v));
      return json({ url: u.toString() });
    }

    if (route === "call") {
      const method = String(b.method ?? "GET").toUpperCase();
      if (!["GET", "POST", "PUT", "PATCH", "DELETE"].includes(method)) return err("bad_request", "method غير مسموح");
      if (method !== "GET" && !integ.allow_write) return err("write_blocked", "الكتابة غير مسموحة لهذا التكامل", 403);
      const path = String(b.path ?? "");
      if (!path.startsWith("/") || /\.\.|:\/\/|\/\/|\\|[\r\n]/.test(path) || path.length > 500) return err("bad_request", "path غير صالح");
      const token = await accessTokenFor(uid, integ);
      if (!token) return err("not_connected", "لم تربط هذه الخدمة بعد", 409);
      const target = new globalThis.URL(integ.api_base.replace(/\/+$/, "") + path);
      if (target.host !== new globalThis.URL(integ.api_base).host) return err("bad_request", "host غير مسموح");
      if (b.query && typeof b.query === "object") for (const [k, v] of Object.entries(b.query)) target.searchParams.set(k, String(v));
      const headers: Record<string, string> = { Accept: "application/json", ...(integ.extra_headers ?? {}), Authorization: `Bearer ${token}` };
      let body: string | undefined;
      if (method !== "GET" && b.body !== undefined) { body = JSON.stringify(b.body); headers["Content-Type"] = "application/json"; }
      const res = await fetch(target, { method, headers, body, redirect: "manual", signal: AbortSignal.timeout(30000) });
      const buf = new Uint8Array(await res.arrayBuffer());
      const truncated = buf.length > MAX_BODY;
      const text = new TextDecoder().decode(truncated ? buf.slice(0, MAX_BODY) : buf);
      return json({ status: res.status, truncated, body: text });
    }
    return err("not_found", "route", 404);
  } catch (e) {
    console.error("integrations error:", (e as Error).message); // message only, never content
    return err("server_error", "خطأ داخلي", 500);
  }
});
