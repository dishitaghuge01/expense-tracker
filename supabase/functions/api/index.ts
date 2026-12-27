import { createRemoteJWKSet } from "npm:jose@6.3.1";
import { supabaseDatabase } from "./database.ts";
import { handleFamilyRequest, inviteKeyFrom, type Services } from "./family.ts";
import { handleRequest } from "./release.ts";
import { signInChecker } from "./sign_in.ts";

function setting(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error("SETTING_MISSING");
  return value;
}

/** Supabase supplies the address and secret key. INVITE_CODE_KEY is ours: 64 random hexadecimal digits. */
async function connect(): Promise<Services> {
  const url = setting("SUPABASE_URL");
  const auth = `${url}/auth/v1`;
  const secretKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? JSON.parse(setting("SUPABASE_SECRET_KEYS")).default;
  return {
    signIn: signInChecker(createRemoteJWKSet(new URL(`${auth}/.well-known/jwks.json`)), auth),
    database: supabaseDatabase(url, secretKey),
    inviteKey: await inviteKeyFrom(setting("INVITE_CODE_KEY")),
  };
}

let connected: Promise<Services> | undefined;

Deno.serve(async (request) => await handleFamilyRequest(request, () => connected ??= connect()) ?? handleRequest(request));
