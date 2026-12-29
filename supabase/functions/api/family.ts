import { type Database, DatabaseError } from "./database.ts";
import type { SignIn } from "./sign_in.ts";

export type Services = { signIn: SignIn; database: Database; inviteKey: CryptoKey };

const MAX_BODY_BYTES = 256 * 1024;

/** Every code the app can receive, with its HTTP status. Messages never repeat what was sent. */
const problems: Record<string, [status: number, message: string]> = {
  INVALID_INPUT: [400, "The request is not valid."],
  INVALID_LABEL: [422, "Names must be short and must not contain account numbers, phone numbers or UPI IDs."],
  AUTH_REQUIRED: [401, "Sign in again."],
  FORBIDDEN: [403, "You are not allowed to do this."],
  NOT_FOUND: [404, "Resource not found."],
  METHOD_NOT_ALLOWED: [405, "This method is not supported."],
  ALIAS_REQUIRED: [409, "Choose the name your family will see first."],
  ALREADY_MEMBER: [409, "You already belong to a household."],
  HOUSEHOLD_FULL: [409, "A household can have five people."],
  TRANSFER_REQUIRED: [409, "The owner cannot leave while others remain."],
  CURSOR_AHEAD: [409, "Start again from the beginning."],
  INVITE_INVALID: [410, "This code is wrong, used or expired. Ask for a new one."],
  TOO_LARGE: [413, "The request is too large."],
  RATE_LIMITED: [429, "Too many tries. Wait an hour."],
  TEMPORARILY_UNAVAILABLE: [503, "This is not available right now. Try again later."],
};

class Problem extends Error {
  constructor(readonly code: keyof typeof problems, readonly headers: Record<string, string> = {}) {
    super(code);
  }
}

type Call = { actor: string; ids: string[]; request: Request; services: Services };
type Route = { path: RegExp; methods: Record<string, (call: Call) => Promise<unknown>> };

const id = "([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})";
const path = (pattern: string) => new RegExp(`^/v1${pattern}$`);

const routes: Route[] = [
  {
    path: path("/me"),
    methods: {
      GET: ({ actor, services }) => services.database("family_me", { p_actor: actor }),
      PATCH: async ({ actor, request, services }) => {
        const { alias } = await body(request, ["alias"]);
        return services.database("family_set_alias", { p_actor: actor, p_alias: text(alias) });
      },
    },
  },
  {
    path: path("/households"),
    methods: {
      POST: async ({ actor, request, services }) => {
        const { name } = await body(request, ["name"]);
        return services.database("family_create", { p_actor: actor, p_name: text(name) });
      },
    },
  },
  {
    path: path("/households/join"),
    methods: {
      POST: async ({ actor, request, services }) => {
        const { code } = await body(request, ["code"]);
        const result = await services.database("family_join", {
          p_actor: actor,
          p_code_digest: await inviteDigest(readCode(text(code)), services.inviteKey),
        }) as { code?: string };
        // Refusals come back as a result here, so that the failed try is still counted.
        if (result.code !== undefined) throw new DatabaseError("P0001", result.code);
        return result;
      },
    },
  },
  {
    path: path(`/households/${id}`),
    methods: {
      PATCH: async ({ actor, ids, request, services }) => {
        const { name } = await body(request, ["name"]);
        return services.database("family_rename", { p_actor: actor, p_household: ids[0], p_name: text(name) });
      },
    },
  },
  {
    path: path(`/households/${id}/leave`),
    methods: {
      POST: ({ actor, ids, services }) => services.database("family_leave", { p_actor: actor, p_household: ids[0] }),
    },
  },
  {
    path: path(`/households/${id}/members/${id}`),
    methods: {
      DELETE: ({ actor, ids, services }) =>
        services.database("family_remove_member", { p_actor: actor, p_household: ids[0], p_member: ids[1] }),
    },
  },
  {
    path: path(`/households/${id}/invites`),
    methods: {
      POST: async ({ actor, ids, services }) => {
        const code = newCode();
        const invite = await services.database("family_invite", {
          p_actor: actor,
          p_household: ids[0],
          p_code_digest: await inviteDigest(code, services.inviteKey),
        }) as Record<string, unknown>;
        // The only time the code is ever shown. Losing this reply means asking for another.
        return { ...invite, code: code.match(/.{4}/g)!.join("-") };
      },
    },
  },
  {
    path: path(`/households/${id}/invites/${id}`),
    methods: {
      DELETE: ({ actor, ids, services }) =>
        services.database("family_revoke_invite", { p_actor: actor, p_household: ids[0], p_invite: ids[1] }),
    },
  },
  {
    path: path(`/households/${id}/sync`),
    methods: {
      GET: ({ actor, ids, request, services }) => {
        const query = new URL(request.url).searchParams;
        return services.database("family_pull", {
          p_actor: actor,
          p_household: ids[0],
          p_cursor: number(query, "cursor", "0"),
          p_limit: Number(number(query, "limit", "100")),
        });
      },
      POST: async ({ actor, ids, request, services }) => {
        const { mutations } = await body(request, ["mutations"]);
        if (!Array.isArray(mutations)) throw new Problem("INVALID_INPUT");
        return services.database("family_push", { p_actor: actor, p_household: ids[0], p_mutations: mutations });
      },
    },
  },
];

/** Undefined when the address is not one of these, so another handler may have it. */
export async function handleFamilyRequest(
  request: Request,
  services: () => Services | Promise<Services>,
): Promise<Response | undefined> {
  const url = new URL(request.url);
  const address = url.pathname.replace(/^\/api(?=\/)/, "");
  const route = routes.find((it) => it.path.test(address));
  if (route === undefined) return undefined;
  const requestId = crypto.randomUUID();
  try {
    if (!Object.hasOwn(route.methods, request.method)) {
      throw new Problem("METHOD_NOT_ALLOWED", { Allow: Object.keys(route.methods).join(", ") });
    }
    const allowed = address.endsWith("/sync") && request.method === "GET" ? ["cursor", "limit"] : [];
    const names = [...url.searchParams.keys()];
    if (names.some((name) => !allowed.includes(name)) || new Set(names).size !== names.length) {
      throw new Problem("INVALID_INPUT");
    }
    const token = /^Bearer ([A-Za-z0-9._-]{1,8192})$/i.exec(request.headers.get("Authorization") ?? "")?.[1];
    if (token === undefined) throw new Problem("AUTH_REQUIRED");
    const available = await services();
    const actor = await available.signIn(token);
    if (actor === null) throw new Problem("AUTH_REQUIRED");
    const data = await route.methods[request.method]({
      actor,
      ids: route.path.exec(address)!.slice(1),
      request,
      services: available,
    });
    return Response.json({ data: data ?? {}, requestId }, { headers: { "Cache-Control": "no-store" } });
  } catch (failure) {
    const problem = failure instanceof Problem ? failure : explain(failure, requestId);
    const [status, message] = problems[problem.code];
    return Response.json(
      { error: { code: problem.code, message, retryable: status === 503 }, requestId },
      { status, headers: { "Cache-Control": "no-store", ...problem.headers } },
    );
  }
}

function explain(failure: unknown, requestId: string): Problem {
  if (failure instanceof DatabaseError) {
    if (failure.reason !== undefined && Object.hasOwn(problems, failure.reason)) return new Problem(failure.reason);
    // PostgreSQL's class 22: a value it could not read.
    if (failure.state.startsWith("22")) return new Problem("INVALID_INPUT");
    // The account was deleted after this token was issued.
    if (failure.state === "23503") return new Problem("AUTH_REQUIRED");
  }
  // Short codes only: any other text could contain something about the person or what they sent.
  const clues = failure instanceof DatabaseError
    ? [failure.reason, failure.state]
    : [(failure as Error)?.message, (failure as Error)?.name];
  const cause = clues.find((clue) => clue !== undefined && /^([A-Z0-9_]{5,40}|[A-Za-z]{1,30}Error)$/.test(clue)) ?? "UNKNOWN";
  console.error(JSON.stringify({ requestId, cause }));
  return new Problem("TEMPORARILY_UNAVAILABLE");
}

/** Exactly these fields, no more and no fewer. */
async function body(request: Request, fields: string[]): Promise<Record<string, unknown>> {
  if (!/^application\/json\s*(;|$)/i.test(request.headers.get("Content-Type") ?? "")) throw new Problem("INVALID_INPUT");
  // Counted while reading, because the declared length can be missing or wrong.
  const parts: Uint8Array[] = [];
  let size = 0;
  for await (const part of request.body ?? []) {
    size += part.byteLength;
    if (size > MAX_BODY_BYTES) throw new Problem("TOO_LARGE");
    parts.push(part);
  }
  let value: unknown;
  try {
    value = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(await new Blob(parts as BlobPart[]).arrayBuffer()));
  } catch {
    throw new Problem("INVALID_INPUT");
  }
  if (typeof value !== "object" || value === null || Object.keys(value).sort().join() !== [...fields].sort().join()) {
    throw new Problem("INVALID_INPUT");
  }
  return value as Record<string, unknown>;
}

function text(value: unknown): string {
  if (typeof value !== "string") throw new Problem("INVALID_INPUT");
  return value;
}

/** Kept as text, because a position can be larger than a JavaScript number holds exactly. */
function number(query: URLSearchParams, name: string, otherwise: string): string {
  const value = query.get(name) ?? otherwise;
  if (!/^[0-9]{1,18}$/.test(value)) throw new Problem("INVALID_INPUT");
  return value;
}

// ---- Invite codes: 16 letters and digits (80 random bits), without I, L, O and U, which are easy to misread.

const letters = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

function newCode(): string {
  // 256 is a multiple of 32, so every letter is equally likely.
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => letters[byte % 32]).join("");
}

function readCode(typed: string): string {
  const code = typed.toUpperCase().replace(/[\s-]/g, "").replace(/O/g, "0").replace(/[IL]/g, "1");
  if (code.length !== 16 || [...code].some((letter) => !letters.includes(letter))) throw new Problem("INVITE_INVALID");
  return code;
}

/** Only this reaches the database, so a copy of the database does not reveal codes that still work. */
async function inviteDigest(code: string, key: CryptoKey): Promise<string> {
  const digest = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(`invite:${code}`));
  return "\\x" + Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

export function inviteKeyFrom(hex: string): Promise<CryptoKey> {
  if (!/^[0-9a-f]{64}$/i.test(hex)) throw new Error("INVITE_KEY_INVALID");
  const bytes = Uint8Array.from(hex.match(/../g)!, (pair) => parseInt(pair, 16));
  return crypto.subtle.importKey("raw", bytes, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
}
