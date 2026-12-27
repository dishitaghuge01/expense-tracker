import pullSample from "../../fixtures/sync/pull.json" with { type: "json" };
import pushSample from "../../fixtures/sync/push.json" with { type: "json" };
import { assert, assertEquals } from "./assert.ts";
import type { asPeople } from "./people.ts";

/** One family's story through the API and a real database: people 1 and 2 share a home, person 3 is a stranger. */
export async function familyFlow(call: ReturnType<typeof asPeople>): Promise<void> {
  const refused = async (expected: [number, string], ...request: Parameters<typeof call>) => {
    const { status, code } = await call(...request);
    assertEquals([status, code], expected);
  };
  const change = (entity: string, id: string, baseVersion: number, value?: unknown) => ({
    mutationId: crypto.randomUUID(), entity, operation: value === undefined ? "delete" : "upsert", id, baseVersion,
    ...(value === undefined ? {} : { value }),
  });

  // Asha sets up a home.
  assertEquals((await call(1, "GET", "/me")).data, { alias: null, household: null });
  await refused([409, "ALIAS_REQUIRED"], 1, "POST", "/households", { name: "घर" });
  await refused([422, "INVALID_LABEL"], 1, "PATCH", "/me", { alias: "asha@bank" });
  await call(1, "PATCH", "/me", { alias: "Asha" });
  await call(2, "PATCH", "/me", { alias: "Ravi" });
  await call(3, "PATCH", "/me", { alias: "Meera" });
  const home = (await call(1, "POST", "/households", { name: "घर" })).data.household;
  assertEquals([home.name, home.role, home.members], ["घर", "owner", 1]);
  await refused([409, "ALREADY_MEMBER"], 1, "POST", "/households", { name: "Second" });
  const at = `/households/${home.id}`;

  // Ravi joins with a code, typed the way people type.
  const invite = (await call(1, "POST", `${at}/invites`)).data;
  assert(/^([0-9A-HJKMNP-TV-Z]{4}-){3}[0-9A-HJKMNP-TV-Z]{4}$/.test(invite.code));
  const cancelled = (await call(1, "POST", `${at}/invites`)).data;
  assertEquals((await call(1, "DELETE", `${at}/invites/${cancelled.inviteId}`)).status, 200);
  await refused([410, "INVITE_INVALID"], 2, "POST", "/households/join", { code: cancelled.code });
  const typed = ` ${invite.code.toLowerCase().replaceAll("-", " ").replaceAll("0", "o").replaceAll("1", "l")} `;
  assertEquals((await call(2, "POST", "/households/join", { code: typed })).data.household.role, "member");
  await refused([410, "INVITE_INVALID"], 3, "POST", "/households/join", { code: invite.code });
  await refused([403, "FORBIDDEN"], 2, "POST", `${at}/invites`);
  await refused([403, "FORBIDDEN"], 2, "PATCH", at, { name: "Mine" });
  assertEquals((await call(1, "PATCH", at, { name: "Our home" })).data.household.name, "Our home");

  // Ravi shares an expense and a refund, then takes the refund back. The phone's tests check that it writes exactly
  // this sample, so what the phone sends is what the server accepts here.
  const start = (await call(1, "GET", `${at}/sync?limit=200`)).data;
  const groceries = start.changes.find((it: any) => it.value?.seedCode === "groceries").id;
  const today = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Kolkata" }).format(new Date());
  const sent = JSON.parse(
    JSON.stringify(pushSample).replaceAll("10000000-0000-4000-8000-000000000001", groceries).replaceAll("2026-12-26", today),
  );
  const [first, refund] = sent.mutations;
  const [shared, expense] = [first.id, first.value];
  const statuses = async () => (await call(2, "POST", `${at}/sync`, sent)).data.results.map((it: any) => it.status);
  assertEquals(await statuses(), ["applied", "applied", "applied"]);
  // The reply got lost, so the phone sends it again.
  assertEquals(await statuses(), ["replayed", "replayed", "replayed"]);
  // Asha's phone receives it.
  const news = (await call(1, "GET", `${at}/sync?cursor=${start.nextCursor}`)).data;
  const ravi = (await call(2, "GET", "/me")).data.household.memberId;
  assertEquals(news.changes.map((it: any) => [it.id, it.op, it.value ?? null]), [
    [shared, "upsert", { ...expense, payerMemberId: ravi, version: 1 }],
    [refund.id, "delete", null],
  ]);
  assertEquals([news.hasMore, news.nextCursor], [false, news.head]);

  // Nobody else can change it, and one refused change does not stop the next.
  const attempts = [change("transaction", shared, 1), change("budget", `${groceries}:${today.slice(0, 7)}`, 0, { limitPaise: 800000 })];
  const results = (await call(1, "POST", `${at}/sync`, { mutations: attempts })).data.results;
  assertEquals(results.map((it: any) => it.code ?? it.status), ["FORBIDDEN", "applied"]);
  // Every kind of change has the fields of the sample that the phone's tests read.
  const fields = (it: any) => `${it.entity} ${it.op} ${Object.keys(it).sort()} ${Object.keys(it.value ?? {}).sort()}`;
  const everything = (await call(1, "GET", `${at}/sync?limit=200`)).data;
  assertEquals(Object.keys(everything).sort(), Object.keys(pullSample.data).sort());
  assertEquals([...new Set(everything.changes.map(fields))].sort(), pullSample.data.changes.map(fields).sort());
  const nothing = change("transaction", crypto.randomUUID(), 0, { ...expense, bankAccount: "x" });
  assertEquals((await call(2, "POST", `${at}/sync`, { mutations: [nothing] })).data.results[0].code, "INVALID_INPUT");

  // A stranger gets the same answer as for a home that does not exist.
  const elsewhere = `/households/${crypto.randomUUID()}`;
  for (const place of [at, elsewhere]) {
    await refused([404, "NOT_FOUND"], 3, "GET", `${place}/sync`);
    await refused([404, "NOT_FOUND"], 3, "POST", `${place}/sync`, { mutations: [first] });
    await refused([404, "NOT_FOUND"], 3, "POST", `${place}/invites`);
    await refused([404, "NOT_FOUND"], 3, "PATCH", place, { name: "Mine" });
    await refused([404, "NOT_FOUND"], 3, "POST", `${place}/leave`);
    await refused([404, "NOT_FOUND"], 3, "DELETE", `${place}/members/${ravi}`);
  }
  await refused([409, "CURSOR_AHEAD"], 1, "GET", `${at}/sync?cursor=999999`);
  await refused([400, "INVALID_INPUT"], 1, "GET", `${at}/sync?limit=201`);

  // Guessing codes is stopped, and the tries are counted even though each was refused.
  for (let i = 0; i < 4; i++) await refused([410, "INVITE_INVALID"], 3, "POST", "/households/join", { code: "0000-0000-0000-000" + i });
  await refused([429, "RATE_LIMITED"], 3, "POST", "/households/join", { code: "0000-0000-0000-0009" });

  // Ravi is removed: his expense goes, and so does his view.
  await refused([409, "TRANSFER_REQUIRED"], 1, "POST", `${at}/leave`);
  assertEquals((await call(1, "DELETE", `${at}/members/${ravi}`)).status, 200);
  const after = (await call(1, "GET", `${at}/sync?cursor=${news.nextCursor}`)).data.changes;
  assertEquals(after.filter((it: any) => it.op === "delete").map((it: any) => it.id).sort(), [shared, ravi].sort());
  await refused([404, "NOT_FOUND"], 2, "GET", `${at}/sync`);
  assertEquals((await call(2, "GET", "/me")).data, { alias: "Ravi", household: null });
  assertEquals((await call(1, "POST", `${at}/leave`)).status, 200);
  await refused([404, "NOT_FOUND"], 1, "GET", `${at}/sync`);
}
