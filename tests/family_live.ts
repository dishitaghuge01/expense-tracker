/**
 * Runs the family story against the local Supabase stack, never a hosted project. People and sign-ins are made up.
 * Needs three rows in auth.users and the stack's own secret key in LOCAL_DATABASE_KEY; see the backend workflow.
 */
import { supabaseDatabase } from "../supabase/functions/api/database.ts";
import { handleFamilyRequest, inviteKeyFrom } from "../supabase/functions/api/family.ts";
import { assert, assertEquals } from "./helpers/assert.ts";
import { familyFlow } from "./helpers/family_flow.ts";
import { asPeople, madeUpSignIns } from "./helpers/people.ts";

const local = "http://127.0.0.1:54321";
const key = Deno.env.get("LOCAL_DATABASE_KEY");
if (!key) throw new Error("LOCAL_DATABASE_KEY is missing.");

// The API as it is really served: it starts, answers, and turns away anyone who is not signed in.
const served = await fetch(`${local}/functions/v1/api/v1/me`);
assertEquals([served.status, (await served.json()).error?.code], [401, "AUTH_REQUIRED"]);

// Without the secret key, the database functions are out of reach even though they are in the public schema.
const direct = await fetch(`${local}/rest/v1/rpc/family_me`, {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ p_actor: crypto.randomUUID() }),
});
await direct.body?.cancel();
assert([401, 403, 404].includes(direct.status), `Calling the database directly gave ${direct.status}`);

const { signIn, token } = await madeUpSignIns();
const services = { signIn, database: supabaseDatabase(local, key), inviteKey: await inviteKeyFrom("ab".repeat(32)) };
await familyFlow(asPeople((request) => handleFamilyRequest(request, () => services), token));
console.log("The family story passed on the local Supabase stack.");
