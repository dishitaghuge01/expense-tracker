import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT } from "npm:jose@6.3.1";
import { signInChecker } from "../../supabase/functions/api/sign_in.ts";

export const issuer = "http://127.0.0.1:54321/auth/v1";

/** Made-up people with their own signing key, standing in for Supabase Auth. */
export const personId = (n: number) => `00000000-0000-4000-8000-00000000010${n}`;

export async function madeUpSignIns() {
  const { publicKey, privateKey } = await generateKeyPair("ES256");
  const keys = createLocalJWKSet({ keys: [{ ...await exportJWK(publicKey), kid: "test", alg: "ES256" }] });
  const claims = { role: "authenticated", aud: "authenticated", iss: issuer };
  const token = (sub: string, changes: Record<string, unknown> = {}, key = privateKey, expires = "5m") =>
    new SignJWT({ ...claims, sub, ...changes }).setProtectedHeader({ alg: "ES256", kid: "test" }).setExpirationTime(expires).sign(key);
  return { signIn: signInChecker(keys, issuer), token };
}

export type Answer = { status: number; data?: any; code?: string };

/** Sends requests to [handle] as one of the made-up people. */
export function asPeople(handle: (request: Request) => Promise<Response | undefined>, token: (sub: string) => Promise<string>) {
  return async (person: number, method: string, path: string, body?: unknown): Promise<Answer> => {
    const response = await handle(new Request(`http://127.0.0.1:54321/api/v1${path}`, {
      method,
      headers: {
        Authorization: `Bearer ${await token(personId(person))}`,
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    }));
    const answer = await response!.json();
    return { status: response!.status, data: answer.data, code: answer.error?.code };
  };
}
