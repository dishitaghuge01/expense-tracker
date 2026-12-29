/** Calls one of the public.family_* functions. They are the only way to the household tables. */
export type Database = (name: string, args: Record<string, unknown>) => Promise<unknown>;

/** [reason] is set only for the short codes our own functions raise. PostgreSQL's own text is never kept. */
export class DatabaseError extends Error {
  constructor(readonly state: string, readonly reason?: string) {
    super("DATABASE_ERROR");
  }
}

export function supabaseDatabase(url: string, secretKey: string): Database {
  const headers: Record<string, string> = { apikey: secretKey, "Content-Type": "application/json" };
  // Older keys are tokens and must be sent as one too. Newer ones start with sb_secret_ and are not.
  if (!secretKey.startsWith("sb_")) headers.Authorization = `Bearer ${secretKey}`;
  return async (name, args) => {
    const response = await fetch(`${url}/rest/v1/rpc/${name}`, {
      method: "POST",
      headers,
      body: JSON.stringify(args),
      signal: AbortSignal.timeout(10_000),
    });
    const text = await response.text();
    if (response.ok) return text === "" ? null : JSON.parse(text);
    let state = `HTTP_${response.status}`;
    let reason: string | undefined;
    try {
      const problem = JSON.parse(text);
      if (/^[0-9A-Z]{5}$/.test(problem.code)) state = problem.code;
      if (state === "P0001") reason = String(problem.message);
    } catch {
      // Not from PostgreSQL. The HTTP status is enough.
    }
    throw new DatabaseError(state, reason);
  };
}
