-- Synthetic people and amounts only. Nothing survives this transaction.
begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_catalog;
select no_plan();

-- Asha owns a home, Ravi joins it, Meera has her own.
insert into auth.users (id) select ('00000000-0000-4000-8000-00000000000' || n)::uuid from generate_series(1, 9) n;
create function pg_temp.u(n integer) returns uuid language sql as $$ select ('00000000-0000-4000-8000-00000000000' || n)::uuid $$;
create function pg_temp.t(n integer) returns text language sql as $$ select '10000000-0000-4000-8000-' || lpad(n::text, 12, '0') $$;
create function pg_temp.digest(code text) returns bytea language sql as $$ select sha256(convert_to(code, 'UTF8')) $$;
create function pg_temp.home(n integer) returns uuid language sql as $$ select (family_me(pg_temp.u(n)) #>> '{household,id}')::uuid $$;
create function pg_temp.category(n integer, seed text) returns text language sql as $$
  select id::text from app_private.shared_categories where household_id = pg_temp.home(n) and seed_code = seed $$;
create sequence pg_temp.mutation;
-- Sends one change and returns "status", or its code when it was refused.
create function pg_temp.send(who integer, entity text, id text, base integer, value jsonb, home uuid default null) returns text language sql as $$
  select coalesce(r ->> 'code', r ->> 'status') from (select family_push(pg_temp.u(who), coalesce(home, pg_temp.home(who)), jsonb_build_array(
    jsonb_build_object('mutationId', pg_temp.t(900000 + nextval('pg_temp.mutation')::integer), 'entity', entity,
      'operation', case when value is null then 'delete' else 'upsert' end, 'id', id, 'baseVersion', base)
    || case when value is null then '{}' else jsonb_build_object('value', value) end)) #> '{results,0}' as r) x $$;
create function pg_temp.expense(who integer, amount bigint, extra jsonb default '{}') returns jsonb language sql as $$
  select jsonb_build_object('kind', 'expense', 'amountPaise', amount, 'reportDate', app_private.today(), 'label', 'Atta',
    'categoryId', pg_temp.category(who, 'groceries')) || extra $$;
create function pg_temp.refund(amount bigint, original text) returns jsonb language sql as $$
  select jsonb_build_object('kind', 'refund', 'amountPaise', amount, 'reportDate', app_private.today(), 'refundOfId', original) $$;
create function pg_temp.seen(who integer, entity text) returns jsonb language sql as $$
  select coalesce(jsonb_object_agg(c ->> 'id', c -> 'value') filter (where c ->> 'op' = 'upsert'), '{}')
  from jsonb_array_elements(family_pull(pg_temp.u(who), pg_temp.home(who), 0, 200) -> 'changes') c where c ->> 'entity' = entity $$;

-- Setting up
select throws_ok($$ select family_create(pg_temp.u(1), 'Home') $$, 'P0001', 'ALIAS_REQUIRED', 'a name is needed before sharing');
select throws_ok($$ select family_set_alias(pg_temp.u(1), 'asha@bank') $$, 'P0001', 'INVALID_LABEL', 'a UPI address is refused as a name');
select family_set_alias(pg_temp.u(n), alias) from (values (1, 'Asha'), (2, 'Ravi'), (3, 'Meera'), (4, 'D'), (5, 'E'), (6, 'F'), (7, 'G')) p (n, alias);
select is(family_create(pg_temp.u(1), 'घर') #>> '{household,role}', 'owner', 'whoever creates a household owns it');
select throws_ok($$ select family_create(pg_temp.u(1), 'Second') $$, 'P0001', 'ALREADY_MEMBER', 'one household per person');
select family_create(pg_temp.u(3), 'Other home');
select is((select count(*)::integer from jsonb_object_keys(pg_temp.seen(1, 'category'))), 10, 'it starts with the ten usual categories');

-- Invites
select family_invite(pg_temp.u(1), pg_temp.home(1), pg_temp.digest('ravi'));
select is(family_join(pg_temp.u(2), pg_temp.digest('wrong')) ->> 'code', 'INVITE_INVALID', 'a wrong code gives nothing away');
select is(family_join(pg_temp.u(2), pg_temp.digest('ravi')) #>> '{household,role}', 'member', 'the right code joins');
select is(family_join(pg_temp.u(4), pg_temp.digest('ravi')) ->> 'code', 'INVITE_INVALID', 'a code works once');
select throws_ok($$ select family_invite(pg_temp.u(2), pg_temp.home(2), pg_temp.digest('x')) $$, 'P0001', 'FORBIDDEN', 'only the owner invites');
select throws_ok($$ select family_invite(pg_temp.u(3), pg_temp.home(1), pg_temp.digest('x')) $$, 'P0001', 'NOT_FOUND', 'an outsider cannot invite');
select family_invite(pg_temp.u(1), pg_temp.home(1), pg_temp.digest('late'));
update app_private.invites set expires_at = now() - interval '1 second' where code_digest = pg_temp.digest('late');
select is(family_join(pg_temp.u(4), pg_temp.digest('late')) ->> 'code', 'INVITE_INVALID', 'an expired code is refused');
select family_revoke_invite(pg_temp.u(1), pg_temp.home(1),
  (family_invite(pg_temp.u(1), pg_temp.home(1), pg_temp.digest('gone')) ->> 'inviteId')::uuid);
select is(family_join(pg_temp.u(4), pg_temp.digest('gone')) ->> 'code', 'INVITE_INVALID', 'a cancelled code is refused');
select family_join(pg_temp.u(4), pg_temp.digest('guess' || n)) from generate_series(1, 2) n;
select is(family_join(pg_temp.u(4), pg_temp.digest('guess')) ->> 'code', 'RATE_LIMITED', 'guessing stops after five tries an hour');
delete from app_private.join_attempts;

-- Sharing
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 0, pg_temp.expense(2, 18600, '{"forWhom":"School"}')), 'applied', 'Ravi shares an expense');
select is(pg_temp.seen(1, 'transaction') #>> array[pg_temp.t(1), 'payerMemberId'], family_me(pg_temp.u(2)) #>> '{household,memberId}', 'Asha sees that Ravi paid');
select is(pg_temp.seen(1, 'transaction') #>> array[pg_temp.t(1), 'forWhom'], 'School', 'and who it was for');
select is(pg_temp.seen(1, 'member') #>> array[family_me(pg_temp.u(2)) #>> '{household,memberId}', 'alias'], 'Ravi', 'and his name');
select is(pg_temp.seen(3, 'transaction'), '{}', 'another household sees nothing');
select throws_ok($$ select family_pull(pg_temp.u(3), pg_temp.home(1), 0) $$, 'P0001', 'NOT_FOUND', 'another household cannot read this one');
select throws_ok($$ select pg_temp.send(3, 'transaction', pg_temp.t(2), 0, pg_temp.expense(3, 1), pg_temp.home(1)) $$, 'P0001', 'NOT_FOUND', 'or write to it');
select is(pg_temp.send(1, 'transaction', pg_temp.t(1), 1, pg_temp.expense(1, 1)), 'FORBIDDEN', 'even the owner cannot change what Ravi paid');
select is(pg_temp.send(1, 'transaction', pg_temp.t(1), 1, null), 'FORBIDDEN', 'or delete it');
select is(pg_temp.send(2, 'transaction', pg_temp.t(2), 0, pg_temp.expense(3, 100)), 'CATEGORY_ARCHIVED', 'a category from another household is refused');
select is(pg_temp.send(2, 'transaction', pg_temp.t(2), 0, pg_temp.expense(2, 100, '{"payerMemberId":"x"}')), 'INVALID_INPUT', 'the payer cannot be claimed');
select is(pg_temp.send(2, 'transaction', pg_temp.t(2), 0, pg_temp.expense(2, 0)), 'INVALID_INPUT', 'zero is refused');
select is(pg_temp.send(2, 'transaction', pg_temp.t(2), 0, pg_temp.expense(2, 1, '{"amountPaise":"1e3"}')), 'INVALID_INPUT', 'an amount must be a whole number');
select is(pg_temp.send(2, 'transaction', pg_temp.t(2), 0, pg_temp.expense(2, 1, '{"label":"call 9876543210"}')), 'INVALID_LABEL', 'a phone number is refused');
select is(pg_temp.send(2, 'transaction', pg_temp.t(2), 0, pg_temp.expense(2, 1, jsonb_build_object('reportDate', app_private.today() + 1))), 'INVALID_DATE', 'tomorrow is refused');
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 1, pg_temp.expense(2, 20000)), 'applied', 'Ravi corrects the amount');
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 1, pg_temp.expense(2, 30000)), 'VERSION_CONFLICT', 'an old copy cannot overwrite it');

-- Refunds
select is(pg_temp.send(1, 'transaction', pg_temp.t(3), 0, pg_temp.refund(100, pg_temp.t(1))), 'INVALID_REFUND_LINK', 'only the payer records a refund');
select is(pg_temp.send(2, 'transaction', pg_temp.t(3), 0, pg_temp.refund(15000, pg_temp.t(1))), 'applied', 'part of it comes back');
select is(pg_temp.send(2, 'transaction', pg_temp.t(4), 0, pg_temp.refund(5001, pg_temp.t(1))), 'INVALID_REFUND_LINK', 'never more than was paid');
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 2, pg_temp.expense(2, 14999)), 'INVALID_REFUND_LINK', 'the expense cannot drop below its refund');
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 2, pg_temp.expense(2, 20000, jsonb_build_object('categoryId', pg_temp.category(2, 'shopping')))), 'applied', 'moving the expense');
select is(pg_temp.seen(1, 'transaction') #>> array[pg_temp.t(3), 'categoryId'], pg_temp.category(1, 'shopping'), 'moves its refund');
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 3, null), 'applied', 'withdrawing the expense');
select is(pg_temp.seen(1, 'transaction'), '{}', 'withdraws its refund');
select is(pg_temp.send(2, 'transaction', pg_temp.t(1), 0, pg_temp.expense(2, 20000)), 'SHARE_WITHDRAWN', 'an old phone cannot bring it back');

-- Repeats and mixed batches
select is(jsonb_path_query_array(family_push(pg_temp.u(2), pg_temp.home(2), jsonb_build_array(one, one, one || '{"baseVersion":1}', '{"mutationId":"bad"}', 7)), '$.results[*].status'),
  '["applied", "replayed", "rejected", "rejected", "rejected"]', 'a repeat is not added twice and bad changes do not stop good ones')
from (select jsonb_build_object('mutationId', pg_temp.t(800001), 'entity', 'transaction', 'operation', 'upsert', 'id', pg_temp.t(10), 'baseVersion', 0, 'value', pg_temp.expense(2, 500)) as one) x;

-- Categories and limits
select is(pg_temp.send(2, 'budget', pg_temp.category(2, 'groceries') || ':2026-12', 0, '{"limitPaise":800000}'), 'FORBIDDEN', 'a member cannot set limits');
select is(pg_temp.send(1, 'budget', pg_temp.category(1, 'groceries') || ':2026-12', 0, '{"limitPaise":800000}'), 'applied', 'the owner can');
select is(pg_temp.seen(2, 'budget') #>> array[pg_temp.category(1, 'groceries') || ':2026-12', 'limitPaise'], '800000', 'and members see it');
select is(pg_temp.send(1, 'budget', pg_temp.category(1, 'groceries') || ':2026-12', 1, null), 'applied', 'it can be removed');
select is(pg_temp.send(1, 'budget', pg_temp.category(1, 'groceries') || ':2026-13', 0, '{"limitPaise":1}'), 'INVALID_INPUT', 'there is no month 13');
select is(pg_temp.send(2, 'category', pg_temp.t(50), 0, '{"name":"Pets"}'), 'FORBIDDEN', 'a member cannot add categories');
select is(pg_temp.send(1, 'category', pg_temp.t(50), 0, '{"name":"Pets"}'), 'applied', 'the owner can');
select is(pg_temp.send(1, 'category', pg_temp.t(51), 0, '{"name":"PETS"}'), 'CATEGORY_NAME_USED', 'names are unique');
select is(pg_temp.send(1, 'category', pg_temp.category(1, 'groceries'), 1, '{"name":"Groceries","archived":true}'), 'applied', 'hiding a category');
select is(pg_temp.send(2, 'transaction', pg_temp.t(11), 0, pg_temp.expense(2, 1)), 'CATEGORY_ARCHIVED', 'stops new expenses in it');
select is(pg_temp.send(2, 'transaction', pg_temp.t(10), 1, pg_temp.expense(2, 600)), 'applied', 'but old ones can still be corrected');

select is(pg_temp.send(1, 'category', pg_temp.t(52), 0, '{}'), 'INVALID_INPUT', 'a category needs a name');

-- Reading in pages gives the same result as reading at once
create temp table paged as with recursive pages as (
  select family_pull(pg_temp.u(1), pg_temp.home(1), 0, 3) as page
  union all select family_pull(pg_temp.u(1), pg_temp.home(1), (page ->> 'nextCursor')::bigint, 3) from pages where (page ->> 'hasMore')::boolean)
  select c from pages, jsonb_array_elements(page -> 'changes') c;
select is((select jsonb_agg(c) from paged), family_pull(pg_temp.u(1), pg_temp.home(1), 0, 200) -> 'changes', 'pages miss and repeat nothing');
select is(family_pull(pg_temp.u(1), pg_temp.home(1), (family_pull(pg_temp.u(1), pg_temp.home(1), 0, 200) ->> 'head')::bigint) -> 'changes', '[]', 'nothing new at the end');
select throws_ok($$ select family_pull(pg_temp.u(1), pg_temp.home(1), 100000) $$, 'P0001', 'CURSOR_AHEAD', 'an impossible position is refused');

-- Leaving
select throws_ok($$ select family_remove_member(pg_temp.u(2), pg_temp.home(2), (family_me(pg_temp.u(1)) #>> '{household,memberId}')::uuid) $$, 'P0001', 'FORBIDDEN', 'a member cannot remove anyone');
select throws_ok($$ select family_leave(pg_temp.u(1), pg_temp.home(1)) $$, 'P0001', 'TRANSFER_REQUIRED', 'the owner cannot abandon the others');
create temp table old_home as select pg_temp.home(2) as id;
select family_remove_member(pg_temp.u(1), pg_temp.home(1), (family_me(pg_temp.u(2)) #>> '{household,memberId}')::uuid);
select is(pg_temp.seen(1, 'transaction'), '{}', 'a removed member takes their expenses with them');
select is(family_me(pg_temp.u(2)) -> 'household', 'null', 'and has no household');
select throws_ok($$ select family_pull(pg_temp.u(2), (select id from old_home), 0) $$, 'P0001', 'NOT_FOUND', 'and can no longer read it');
select throws_ok($$ select pg_temp.send(2, 'transaction', pg_temp.t(12), 0, '{}', (select id from old_home)) $$, 'P0001', 'NOT_FOUND', 'or write to it');

-- Five people at most
select family_invite(pg_temp.u(1), pg_temp.home(1), pg_temp.digest('seat' || n)) from generate_series(1, 4) n;
select family_join(pg_temp.u(p), pg_temp.digest('seat' || s)) from (values (2, 1), (4, 2), (5, 3), (6, 4)) j (p, s);
select throws_ok($$ select family_invite(pg_temp.u(1), pg_temp.home(1), pg_temp.digest('sixth')) $$, 'P0001', 'HOUSEHOLD_FULL', 'five people is the most');
select is((family_me(pg_temp.u(1)) #>> '{household,members}')::integer, 5, 'all five are in');
select family_leave(pg_temp.u(3), pg_temp.home(3));
select is(family_me(pg_temp.u(3)) -> 'household', 'null', 'the last person leaving erases the household');

-- Nobody reaches this without the API
select ok(not has_function_privilege(role_name, p.oid, 'EXECUTE'), role_name || ' cannot call ' || p.proname)
from pg_proc p cross join (values ('anon'), ('authenticated')) roles (role_name)
where (p.pronamespace = 'public'::regnamespace and p.proname like 'family\_%') or p.pronamespace = 'app_private'::regnamespace;
select ok(has_function_privilege('service_role', p.oid, 'EXECUTE'), 'the API can call ' || p.proname)
from pg_proc p where p.pronamespace = 'public'::regnamespace and p.proname like 'family\_%';
select ok(relrowsecurity, relname || ' has row security') from pg_class where relnamespace = 'app_private'::regnamespace and relkind = 'r';
select ok(not has_table_privilege(role_name, c.oid, 'SELECT, INSERT, UPDATE, DELETE'), role_name || ' cannot touch ' || relname)
from pg_class c cross join (values ('anon'), ('authenticated'), ('service_role')) roles (role_name)
where relnamespace = 'app_private'::regnamespace and relkind = 'r';

select * from finish();
rollback;
