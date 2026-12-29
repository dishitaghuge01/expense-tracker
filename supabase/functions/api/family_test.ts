import { errors, generateKeyPair } from "npm:jose@6.3.1";
import { assert, assertEquals } from "../../../tests/helpers/assert.ts";
import { issuer, madeUpSignIns, personId } from "../../../tests/helpers/people.ts";
import { type Database, DatabaseError, supabaseDatabase } from "./database.ts";
import { handleFamilyRequest, inviteKeyFrom, type Services } from "./family.ts";
import { signInChecker } from "./sign_in.ts";

const people = await madeUpSignIns();
const inviteKey = await inviteKeyFrom("ab".repeat(32));
const home = "/v1/households/10000000-0000-4000-8000-000000000001";
const marker = "synthetic-untrusted-input";

type Sent = { name: string; args: Record<string, unknown> };

/** Sends one request, with a database that only writes down what it was asked. */
async function send(
  path: string,
  init: RequestInit & { token?: string | null; services?: Partial<Services>; answer?: Database } = {},
) {
  const calls: Sent[] = [];
  const headers = new Headers(init.headers);
  const token = init.token === undefined ? await people.token(personId(1)) : init.token;
  if (token !== null) headers.set("Authorization", `Bearer ${token}`);
  if (init.body != null && !headers.has("Content-Type")) headers.set("Content-Type", "application/json");
  const logged: string[] = [];
  const print = console.error;
  console.error = (line: string) => logged.push(line);
  try {
    const response = await handleFamilyRequest(new Request(`http://127.0.0.1:54321${path}`, { ...init, headers }), () => ({
      signIn: people.signIn,
      inviteKey,
      database: async (name, args) => {
        calls.push({ name, args });
        return await init.answer?.(name, args) ?? {};
      },
      ...init.services,
    }));
    if (response === undefined) return { status: 0, calls, logged, text: "", body: null };
    assertEquals(response.headers.get("cache-control"), "no-store");
    const text = await response.text();
    assert(!text.includes(marker) && !logged.join().includes(marker), "Nothing sent may come back or be logged");
    return { status: response.status, calls, logged, text, body: JSON.parse(text), allow: response.headers.get("allow") };
  } finally {
    console.error = print;
  }
}

const json = (value: unknown) => ({ method: "POST", body: JSON.stringify(value) });

Deno.test("family: only a current sign-in from our own Supabase project gets through", async () => {
  const stranger = await generateKeyPair("ES256");
  const id = personId(1);
  const [header, payload] = (await people.token(id)).split(".");
  const bad: Record<string, string | null> = {
    missing: null,
    nonsense: marker,
    "someone else's key": await people.token(id, {}, stranger.privateKey),
    expired: await people.token(id, {}, undefined, "-1m"),
    "another project": await people.token(id, { iss: "https://other.supabase.co/auth/v1" }),
    "another audience": await people.token(id, { aud: "other" }),
    "a server role": await people.token(id, { role: "service_role" }),
    anonymous: await people.token(id, { is_anonymous: true }),
    "no person": await people.token("not-a-person"),
    unsigned: `${btoa('{"alg":"none"}').replace(/=/g, "")}.${payload}.`,
    "signature removed": `${header}.${payload}.`,
  };
  for (const [what, token] of Object.entries(bad)) {
    const result = await send("/v1/me", { token });
    assertEquals([what, result.status, result.body.error.code, result.calls.length], [what, 401, "AUTH_REQUIRED", 0]);
  }
  const good = await send("/api/v1/me");
  assertEquals([good.status, good.calls], [200, [{ name: "family_me", args: { p_actor: id } }]]);
});

Deno.test("family: the person is always the one signed in, never one named in the request", async () => {
  for (const body of [{ alias: "A", p_actor: personId(2) }, { alias: "A", userId: personId(2) }]) {
    const result = await send("/v1/me", { ...json(body), method: "PATCH" });
    assertEquals([result.status, result.calls.length], [400, 0]);
  }
  assertEquals((await send(`/v1/me?p_actor=${personId(2)}`)).status, 400);
});

Deno.test("family: unreachable sign-in keys or missing settings are our fault, not a bad sign-in", async () => {
  for (const failure of [new errors.JWKSTimeout(), new errors.JOSEError("Expected 200 OK"), new TypeError("network " + marker)]) {
    const result = await send("/v1/me", { services: { signIn: signInChecker(() => Promise.reject(failure), issuer) } });
    assertEquals([result.status, result.body.error.retryable], [503, true]);
  }
  const response = await handleFamilyRequest(
    new Request("http://127.0.0.1/v1/me", { headers: { Authorization: `Bearer ${await people.token(personId(1))}` } }),
    () => Promise.reject(new Error("SETTING_MISSING")),
  );
  assertEquals(response!.status, 503);
});

Deno.test("family: bad requests never reach the database", async () => {
  const cases: [string, RequestInit, number][] = [
    ["/v1/households", { method: "POST" }, 400],
    ["/v1/households", { ...json({ name: "x" }), headers: { "Content-Type": "text/plain" } }, 400],
    ["/v1/households", { method: "POST", body: `{"name":"${marker}` }, 400],
    ["/v1/households", { method: "POST", body: new Uint8Array([0x7b, 0xff, 0x7d]) }, 400],
    ["/v1/households", json(null), 400],
    ["/v1/households", json([]), 400],
    ["/v1/households", json({}), 400],
    ["/v1/households", json({ name: 7 }), 400],
    ["/v1/households", json({ name: "x".repeat(256 * 1024) }), 413],
    ["/v1/households", { method: "GET" }, 405],
    ["/v1/me", { method: "DELETE" }, 405],
    ["/v1/me", { method: "OPTIONS" }, 405],
    [`${home}/sync`, json({ mutations: {} }), 400],
    [`${home}/sync?cursor=-1`, {}, 400],
    [`${home}/sync?cursor=1.5`, {}, 400],
    [`${home}/sync?cursor=1&cursor=2`, {}, 400],
    [`${home}/sync?limit=x`, {}, 400],
    [`${home}/sync?${marker}=1`, {}, 400],
    ["/v1/households/join", json({ code: "short" }), 410],
    ["/v1/households/join", json({ code: "U".repeat(16) }), 410],
  ];
  for (const [path, init, status] of cases) {
    const result = await send(path, init);
    assertEquals([path, result.status, result.calls.length], [path, status, 0]);
  }
  assertEquals((await send("/v1/me", { method: "PUT" })).allow, "GET, PATCH");
  for (const path of ["/v1/release", "/v1/other", "/v2/me", "/v1/me/", "/v1/households/nonsense/sync", "/api/api/v1/me"]) {
    assertEquals([path, (await send(path)).status], [path, 0]);
  }
});

Deno.test("family: each invite code is new, and only its keyed hash is stored", async () => {
  const made = await Promise.all(Array.from({ length: 50 }, () => send(`${home}/invites`, { method: "POST" })));
  const codes = made.map((it) => it.body.data.code as string);
  assertEquals(new Set(codes).size, 50);
  const stored = made[0].calls[0].args.p_code_digest as string;
  assert(/^\\x[0-9a-f]{64}$/.test(stored));
  // The same code finds its way back to the same hash, but not with another key.
  const digest = async (services: Partial<Services> = {}) =>
    (await send("/v1/households/join", { ...json({ code: codes[0] }), services })).calls[0]?.args.p_code_digest;
  assertEquals(await digest(), stored);
  let other: unknown;
  await send("/v1/households/join", {
    ...json({ code: codes[0] }),
    services: { inviteKey: await inviteKeyFrom("cd".repeat(32)), database: (_, args) => Promise.resolve((other = args.p_code_digest, {})) },
  });
  assert(other !== undefined && other !== stored);
  for (const key of ["", "ab", "zz".repeat(32)]) {
    let refused = false;
    try {
      await inviteKeyFrom(key);
    } catch {
      refused = true;
    }
    assert(refused, "A weak or broken key must be refused");
  }
});

Deno.test("family: database failures become safe answers", async () => {
  const cases: [Error, number, string][] = [
    [new DatabaseError("P0001", "FORBIDDEN"), 403, "FORBIDDEN"],
    [new DatabaseError("P0001", marker), 503, "TEMPORARILY_UNAVAILABLE"],
    [new DatabaseError("P0001", "constructor"), 503, "TEMPORARILY_UNAVAILABLE"],
    [new DatabaseError("22P05"), 400, "INVALID_INPUT"],
    [new DatabaseError("23503"), 401, "AUTH_REQUIRED"],
    [new DatabaseError("P0001", "SOMETHING_NEW"), 503, "TEMPORARILY_UNAVAILABLE"],
    [new DatabaseError("40P01"), 503, "TEMPORARILY_UNAVAILABLE"],
    [new DOMException(marker, "TimeoutError"), 503, "TEMPORARILY_UNAVAILABLE"],
  ];
  for (const [failure, status, code] of cases) {
    const result = await send("/v1/me", { answer: () => Promise.reject(failure) });
    assertEquals([result.status, result.body.error.code, result.logged.length], [status, code, status === 503 ? 1 : 0]);
  }
});

Deno.test("family: the database key goes only to the database, in the form each kind of key needs", async () => {
  const real = globalThis.fetch;
  const seen: { url: string; headers: Headers }[] = [];
  let reply = () => Response.json({ ok: true });
  globalThis.fetch = (input, init) => {
    seen.push({ url: String(input), headers: new Headers(init?.headers) });
    return Promise.resolve(reply());
  };
  try {
    assertEquals(await supabaseDatabase("https://x.test", "eyJ.old.key")("family_me", {}), { ok: true });
    reply = () => new Response(null, { status: 204 });
    assertEquals(await supabaseDatabase("https://x.test", "sb_secret_new")("family_leave", {}), null);
    assertEquals(seen.map((it) => [it.url, it.headers.get("apikey"), it.headers.get("authorization")]), [
      ["https://x.test/rest/v1/rpc/family_me", "eyJ.old.key", "Bearer eyJ.old.key"],
      ["https://x.test/rest/v1/rpc/family_leave", "sb_secret_new", null],
    ]);
    const failures: [() => Response, string, string | undefined][] = [
      [() => Response.json({ code: "P0001", message: "NOT_FOUND" }, { status: 400 }), "P0001", "NOT_FOUND"],
      [() => Response.json({ code: "23505", message: marker }, { status: 409 }), "23505", undefined],
      [() => new Response(marker, { status: 502 }), "HTTP_502", undefined],
    ];
    for (const [answer, state, reason] of failures) {
      reply = answer;
      const failure = await supabaseDatabase("https://x.test", "k")("family_me", {}).then(() => null, (it) => it);
      assertEquals([failure.state, failure.reason, failure.message], [state, reason, "DATABASE_ERROR"]);
    }
  } finally {
    globalThis.fetch = real;
  }
});
