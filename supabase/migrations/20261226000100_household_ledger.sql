-- Households, invites and the shared ledger.
-- Tables are reachable only through the public.family_* functions below, and only by service_role: the API checks the
-- signed-in user and passes that user's ID as p_actor. Every function checks membership again in its own transaction.

create function app_private.is_label(value text, longest integer) returns boolean
language sql immutable set search_path = '' as $$
  select value = btrim(value) and value is nfc normalized and char_length(value) between 1 and longest
    and value !~ '[\u0001-\u001f\u007f-\u009f]'
    -- The app refuses these too: long numbers and UPI or e-mail addresses.
    and value !~ '[0-9]{9,}' and value !~ '[A-Za-z0-9._-]+@[A-Za-z][A-Za-z0-9.-]+'
$$;

create table app_private.profiles (
  user_id uuid primary key references auth.users (id),
  alias text not null check (app_private.is_label(alias, 40)),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table app_private.households (
  id uuid primary key default gen_random_uuid(),
  name text not null check (app_private.is_label(name, 60)),
  sync_seq bigint not null default 0,
  created_at timestamptz not null default now()
);

create table app_private.memberships (
  id uuid primary key default gen_random_uuid(),
  household_id uuid not null references app_private.households (id) on delete cascade,
  user_id uuid not null references app_private.profiles (user_id),
  role text not null check (role in ('owner', 'member')),
  state text not null default 'active' check (state in ('active', 'left', 'removed')),
  joined_at timestamptz not null default now(),
  ended_at timestamptz,
  check ((state = 'active') = (ended_at is null)),
  unique (household_id, id)
);
create unique index memberships_one_household on app_private.memberships (user_id) where state = 'active';
create unique index memberships_one_owner on app_private.memberships (household_id) where state = 'active' and role = 'owner';
create index memberships_by_household on app_private.memberships (household_id, state);

create table app_private.invites (
  id uuid primary key default gen_random_uuid(),
  household_id uuid not null references app_private.households (id) on delete cascade,
  -- Keyed hash made by the API. The code itself is never stored.
  code_digest bytea not null unique check (octet_length(code_digest) = 32),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '24 hours',
  used_at timestamptz,
  revoked_at timestamptz
);
create index invites_by_household on app_private.invites (household_id, created_at);

create table app_private.join_attempts (
  user_id uuid not null,
  attempted_at timestamptz not null default clock_timestamp()
);
create index join_attempts_by_user on app_private.join_attempts (user_id, attempted_at);

create table app_private.shared_categories (
  household_id uuid not null references app_private.households (id) on delete cascade,
  id uuid not null default gen_random_uuid(),
  seed_code text,
  name text not null check (app_private.is_label(name, 80)),
  archived_at timestamptz,
  version bigint not null default 1,
  primary key (household_id, id),
  unique (household_id, seed_code)
);
create unique index shared_categories_name on app_private.shared_categories (household_id, lower(name)) where archived_at is null;

create table app_private.shared_budgets (
  household_id uuid not null,
  category_id uuid not null,
  month date not null check (extract(day from month) = 1),
  limit_paise bigint not null check (limit_paise between 1 and 100000000000),
  version bigint not null default 1,
  primary key (household_id, category_id, month),
  foreign key (household_id, category_id) references app_private.shared_categories (household_id, id) on delete cascade
);

create table app_private.shared_transactions (
  household_id uuid not null,
  id uuid not null,
  payer_membership_id uuid not null,
  kind text not null check (kind in ('expense', 'refund')),
  amount_paise bigint not null check (amount_paise between 1 and 100000000000),
  report_date date not null,
  label text check (app_private.is_label(label, 80)),
  category_id uuid not null,
  for_whom text check (app_private.is_label(for_whom, 40)),
  refund_of_id uuid,
  version bigint not null default 1,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (household_id, id),
  check ((kind = 'refund') = (refund_of_id is not null)),
  foreign key (household_id, payer_membership_id) references app_private.memberships (household_id, id) on delete cascade,
  foreign key (household_id, category_id) references app_private.shared_categories (household_id, id) on delete cascade,
  foreign key (household_id, refund_of_id) references app_private.shared_transactions (household_id, id) on delete cascade
);
create index shared_transactions_by_payer on app_private.shared_transactions (household_id, payer_membership_id);
create index shared_transactions_by_category on app_private.shared_transactions (household_id, category_id);
create index shared_transactions_refunds on app_private.shared_transactions (household_id, refund_of_id) where refund_of_id is not null;

-- One row per thing that ever existed, holding only when it last changed. Reading from 0 therefore always gives a
-- complete current copy. Deleted things stay as a marker, so a withdrawn expense can never be sent again by an old phone.
create table app_private.changes (
  household_id uuid not null references app_private.households (id) on delete cascade,
  entity text not null check (entity in ('household', 'member', 'category', 'budget', 'transaction')),
  key text not null,
  seq bigint not null,
  deleted boolean not null default false,
  primary key (household_id, entity, key),
  unique (household_id, seq)
);

-- Answers already given, so a request repeated after a lost reply is not applied twice.
create table app_private.applied_mutations (
  membership_id uuid not null references app_private.memberships (id) on delete cascade,
  mutation_id uuid not null,
  request_hash bytea not null,
  version bigint,
  applied_at timestamptz not null default now(),
  primary key (membership_id, mutation_id)
);
create index applied_mutations_by_time on app_private.applied_mutations (applied_at);

do $$
declare t text;
begin
  for t in select tablename from pg_tables where schemaname = 'app_private' loop
    execute format('alter table app_private.%I enable row level security', t);
  end loop;
end $$;

-- ---- Helpers. Errors are short codes: the message is the code, and never repeats what was sent.

create function app_private.fail(code text) returns void language plpgsql set search_path = '' as $$
begin
  raise exception '%', code using errcode = 'P0001';
end $$;

create function app_private.require(ok boolean, code text) returns void language plpgsql set search_path = '' as $$
begin
  if ok is not true then raise exception '%', code using errcode = 'P0001'; end if;
end $$;

/* Takes the household lock and returns the caller's active membership. Everything that writes starts here. */
create function app_private.enter(p_actor uuid, p_household uuid) returns app_private.memberships
language plpgsql set search_path = '' as $$
declare found_member app_private.memberships;
begin
  perform 1 from app_private.households where id = p_household for update;
  select * into found_member from app_private.memberships
    where household_id = p_household and user_id = p_actor and state = 'active';
  -- The same answer for "does not exist" and "not yours".
  perform app_private.require(found_member.id is not null, 'NOT_FOUND');
  return found_member;
end $$;

/* The caller must hold the household lock, so numbers become visible in order. */
create function app_private.note_change(p_household uuid, p_entity text, p_key text, p_deleted boolean default false)
returns void language plpgsql set search_path = '' as $$
declare next_seq bigint;
begin
  update app_private.households set sync_seq = sync_seq + 1 where id = p_household returning sync_seq into next_seq;
  insert into app_private.changes values (p_household, p_entity, p_key, next_seq, p_deleted)
    on conflict (household_id, entity, key) do update set seq = excluded.seq, deleted = excluded.deleted;
end $$;

create function app_private.add_member(p_household uuid, p_actor uuid, p_role text) returns uuid
language plpgsql set search_path = '' as $$
declare member_id uuid;
begin
  insert into app_private.memberships (household_id, user_id, role) values (p_household, p_actor, p_role)
    returning id into member_id;
  perform app_private.note_change(p_household, 'member', member_id::text);
  return member_id;
end $$;

/* A person's shared expenses leave with them, on every phone. */
create function app_private.end_membership(p_member app_private.memberships, p_state text) returns void
language plpgsql set search_path = '' as $$
declare shared record;
begin
  for shared in select id from app_private.shared_transactions
      where household_id = p_member.household_id and payer_membership_id = p_member.id order by id loop
    perform app_private.note_change(p_member.household_id, 'transaction', shared.id::text, true);
  end loop;
  delete from app_private.shared_transactions
    where household_id = p_member.household_id and payer_membership_id = p_member.id;
  update app_private.memberships set state = p_state, ended_at = now() where id = p_member.id;
  perform app_private.note_change(p_member.household_id, 'member', p_member.id::text, true);
end $$;

create function app_private.today() returns date language sql stable set search_path = '' as $$
  select (now() at time zone 'Asia/Kolkata')::date
$$;

/* Refuses unknown fields, so a private one added to the app by mistake is never accepted here. */
create function app_private.require_fields(p_value jsonb, p_allowed text[]) returns void
language plpgsql set search_path = '' as $$
begin
  perform app_private.require(jsonb_typeof(p_value) = 'object', 'INVALID_INPUT');
  perform app_private.require(not exists (select 1 from jsonb_object_keys(p_value) k where k <> all (p_allowed)), 'INVALID_INPUT');
end $$;

-- ---- Changes sent by a phone. Each returns the new version, or null after a delete.

create function app_private.change_transaction(p_member app_private.memberships, p_id uuid, p_base bigint, p_value jsonb)
returns bigint language plpgsql set search_path = '' as $$
declare
  h uuid := p_member.household_id;
  old app_private.shared_transactions;
  original app_private.shared_transactions;
  refund record;
  v_amount bigint; v_date date; v_category uuid; v_label text; v_for text; v_refund_of uuid; v_kind text;
  refunded bigint; earliest date;
begin
  select * into old from app_private.shared_transactions where household_id = h and id = p_id;
  if old.id is null then
    perform app_private.require(not exists (
      select 1 from app_private.changes where household_id = h and entity = 'transaction' and key = p_id::text), 'SHARE_WITHDRAWN');
    perform app_private.require(p_value is not null and p_base = 0, 'NOT_FOUND');
  else
    -- Not even the owner may change what someone else paid.
    perform app_private.require(old.payer_membership_id = p_member.id, 'FORBIDDEN');
    perform app_private.require(old.version = p_base, 'VERSION_CONFLICT');
  end if;

  if p_value is null then
    for refund in select id from app_private.shared_transactions where household_id = h and refund_of_id = p_id order by id loop
      perform app_private.note_change(h, 'transaction', refund.id::text, true);
    end loop;
    delete from app_private.shared_transactions where household_id = h and id = p_id;
    perform app_private.note_change(h, 'transaction', p_id::text, true);
    return null;
  end if;

  perform app_private.require_fields(p_value, array['kind', 'amountPaise', 'reportDate', 'label', 'categoryId', 'forWhom', 'refundOfId']);
  v_kind := p_value ->> 'kind';
  v_amount := (p_value ->> 'amountPaise')::bigint;
  v_date := (p_value ->> 'reportDate')::date;
  v_category := (p_value ->> 'categoryId')::uuid;
  v_label := p_value ->> 'label';
  v_for := p_value ->> 'forWhom';
  v_refund_of := (p_value ->> 'refundOfId')::uuid;
  perform app_private.require(v_kind in ('expense', 'refund') and v_amount between 1 and 100000000000, 'INVALID_INPUT');
  perform app_private.require(v_date between app_private.today() - interval '24 months' and app_private.today(), 'INVALID_DATE');
  perform app_private.require((v_kind = 'refund') = (v_refund_of is not null), 'INVALID_REFUND_LINK');
  if old.id is not null then
    perform app_private.require(v_kind = old.kind and v_refund_of is not distinct from old.refund_of_id, 'INVALID_REFUND_LINK');
  end if;

  if v_kind = 'refund' then
    select * into original from app_private.shared_transactions
      where household_id = h and id = v_refund_of and kind = 'expense' and payer_membership_id = p_member.id;
    select coalesce(sum(amount_paise), 0) into refunded from app_private.shared_transactions
      where household_id = h and refund_of_id = v_refund_of and id <> p_id;
    perform app_private.require(
      original.id is not null and v_date >= original.report_date and refunded + v_amount <= original.amount_paise, 'INVALID_REFUND_LINK');
    -- A refund always carries the details of its expense.
    v_category := original.category_id;
    v_label := original.label;
    v_for := original.for_whom;
  else
    if v_category is distinct from old.category_id then
      perform app_private.require(exists (select 1 from app_private.shared_categories
        where household_id = h and id = v_category and archived_at is null), 'CATEGORY_ARCHIVED');
    end if;
    select coalesce(sum(amount_paise), 0), min(report_date) into refunded, earliest from app_private.shared_transactions
      where household_id = h and refund_of_id = p_id;
    perform app_private.require(refunded <= v_amount and coalesce(earliest >= v_date, true), 'INVALID_REFUND_LINK');
  end if;

  if old.id is null then
    insert into app_private.shared_transactions
      (household_id, id, payer_membership_id, kind, amount_paise, report_date, label, category_id, for_whom, refund_of_id)
      values (h, p_id, p_member.id, v_kind, v_amount, v_date, v_label, v_category, v_for, v_refund_of);
  else
    update app_private.shared_transactions set amount_paise = v_amount, report_date = v_date, label = v_label,
      category_id = v_category, for_whom = v_for, version = version + 1, updated_at = now() where household_id = h and id = p_id;
    for refund in update app_private.shared_transactions
        set label = v_label, category_id = v_category, for_whom = v_for, version = version + 1, updated_at = now()
        where household_id = h and refund_of_id = p_id returning id loop
      perform app_private.note_change(h, 'transaction', refund.id::text);
    end loop;
  end if;
  perform app_private.note_change(h, 'transaction', p_id::text);
  return p_base + 1;
end $$;

create function app_private.change_category(p_member app_private.memberships, p_id uuid, p_base bigint, p_value jsonb)
returns bigint language plpgsql set search_path = '' as $$
declare
  h uuid := p_member.household_id;
  old app_private.shared_categories;
  v_name text; v_archived boolean;
begin
  perform app_private.require(p_member.role = 'owner', 'FORBIDDEN');
  select * into old from app_private.shared_categories where household_id = h and id = p_id;
  perform app_private.require(coalesce(old.version, 0) = p_base, case when old.id is null then 'NOT_FOUND' else 'VERSION_CONFLICT' end);
  -- Old expenses keep their category, so it is hidden rather than deleted.
  perform app_private.require(p_value is not null, 'INVALID_INPUT');
  perform app_private.require_fields(p_value, array['name', 'archived']);
  v_name := p_value ->> 'name';
  v_archived := coalesce((p_value ->> 'archived')::boolean, false);
  if v_archived then
    perform app_private.require(exists (select 1 from app_private.shared_categories
      where household_id = h and id <> p_id and archived_at is null), 'LAST_CATEGORY');
  end if;
  if old.id is null then
    perform app_private.require((select count(*) < 100 from app_private.shared_categories where household_id = h), 'TOO_MANY');
    insert into app_private.shared_categories (household_id, id, name, archived_at)
      values (h, p_id, v_name, case when v_archived then now() end);
  else
    update app_private.shared_categories set name = v_name, version = version + 1,
      archived_at = case when v_archived then coalesce(archived_at, now()) end where household_id = h and id = p_id;
  end if;
  perform app_private.note_change(h, 'category', p_id::text);
  return p_base + 1;
exception when unique_violation then
  perform app_private.fail('CATEGORY_NAME_USED');
end $$;

/* The key is "<category>:<YYYY-MM>". */
create function app_private.change_budget(p_member app_private.memberships, p_key text, p_base bigint, p_value jsonb)
returns bigint language plpgsql set search_path = '' as $$
declare
  h uuid := p_member.household_id;
  v_category uuid; v_month date; v_limit bigint; old_version bigint;
begin
  perform app_private.require(p_member.role = 'owner', 'FORBIDDEN');
  perform app_private.require(p_key ~ '^[0-9a-f-]{36}:[0-9]{4}-[0-9]{2}$', 'INVALID_INPUT');
  v_category := split_part(p_key, ':', 1)::uuid;
  v_month := (split_part(p_key, ':', 2) || '-01')::date;
  select version into old_version from app_private.shared_budgets where household_id = h and category_id = v_category and month = v_month;
  perform app_private.require(coalesce(old_version, 0) = p_base, 'VERSION_CONFLICT');
  if p_value is null then
    perform app_private.require(old_version is not null, 'NOT_FOUND');
    delete from app_private.shared_budgets where household_id = h and category_id = v_category and month = v_month;
    perform app_private.note_change(h, 'budget', p_key, true);
    return null;
  end if;
  perform app_private.require_fields(p_value, array['limitPaise']);
  v_limit := (p_value ->> 'limitPaise')::bigint;
  perform app_private.require(v_limit between 1 and 100000000000, 'INVALID_INPUT');
  perform app_private.require(exists (select 1 from app_private.shared_categories
    where household_id = h and id = v_category and archived_at is null), 'CATEGORY_ARCHIVED');
  insert into app_private.shared_budgets values (h, v_category, v_month, v_limit)
    on conflict (household_id, category_id, month) do update set limit_paise = excluded.limit_paise,
      version = app_private.shared_budgets.version + 1;
  perform app_private.note_change(h, 'budget', p_key);
  return p_base + 1;
end $$;

-- ---- What the API may call.

create function public.family_me(p_actor uuid) returns jsonb language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'alias', (select alias from app_private.profiles where user_id = p_actor),
    'household', (
      select jsonb_build_object('id', h.id, 'name', h.name, 'role', m.role, 'memberId', m.id, 'members',
        (select count(*) from app_private.memberships x where x.household_id = h.id and x.state = 'active'))
      from app_private.memberships m join app_private.households h on h.id = m.household_id
      where m.user_id = p_actor and m.state = 'active'))
$$;

create function public.family_set_alias(p_actor uuid, p_alias text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare member app_private.memberships;
begin
  perform app_private.require(app_private.is_label(p_alias, 40), 'INVALID_LABEL');
  select * into member from app_private.memberships where user_id = p_actor and state = 'active';
  if member.id is not null then perform app_private.enter(p_actor, member.household_id); end if;
  insert into app_private.profiles (user_id, alias) values (p_actor, p_alias)
    on conflict (user_id) do update set alias = excluded.alias, updated_at = now();
  if member.id is not null then perform app_private.note_change(member.household_id, 'member', member.id::text); end if;
  return public.family_me(p_actor);
end $$;

create function public.family_create(p_actor uuid, p_name text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare h uuid; category record;
begin
  perform app_private.require(app_private.is_label(p_name, 60), 'INVALID_LABEL');
  perform 1 from app_private.profiles where user_id = p_actor for update;
  perform app_private.require(found, 'ALIAS_REQUIRED');
  perform app_private.require(not exists (
    select 1 from app_private.memberships where user_id = p_actor and state = 'active'), 'ALREADY_MEMBER');
  insert into app_private.households (name) values (p_name) returning id into h;
  perform app_private.note_change(h, 'household', h::text);
  perform app_private.add_member(h, p_actor, 'owner');
  for category in insert into app_private.shared_categories (household_id, seed_code, name)
      select h, code, name from (values ('groceries', 'Groceries'), ('eating_out', 'Eating out'), ('transport', 'Transport'),
        ('shopping', 'Shopping'), ('utilities', 'Utilities'), ('housing', 'Housing'), ('healthcare', 'Healthcare'),
        ('education', 'Education'), ('family_support', 'Family support'), ('other', 'Other')) as base (code, name)
      returning id loop
    perform app_private.note_change(h, 'category', category.id::text);
  end loop;
  return public.family_me(p_actor);
end $$;

create function public.family_rename(p_actor uuid, p_household uuid, p_name text) returns jsonb
language plpgsql security definer set search_path = '' as $$
begin
  perform app_private.require((app_private.enter(p_actor, p_household)).role = 'owner', 'FORBIDDEN');
  perform app_private.require(app_private.is_label(p_name, 60), 'INVALID_LABEL');
  update app_private.households set name = p_name where id = p_household;
  perform app_private.note_change(p_household, 'household', p_household::text);
  return public.family_me(p_actor);
end $$;

create function public.family_invite(p_actor uuid, p_household uuid, p_code_digest bytea) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare made app_private.invites;
begin
  perform app_private.require((app_private.enter(p_actor, p_household)).role = 'owner', 'FORBIDDEN');
  perform app_private.require((select count(*) < 5 from app_private.memberships
    where household_id = p_household and state = 'active'), 'HOUSEHOLD_FULL');
  perform app_private.require((
    select count(*) < 10 and count(*) filter (where used_at is null and revoked_at is null and expires_at > now()) < 5
    from app_private.invites where household_id = p_household and created_at > now() - interval '24 hours'), 'RATE_LIMITED');
  insert into app_private.invites (household_id, code_digest) values (p_household, p_code_digest) returning * into made;
  return jsonb_build_object('inviteId', made.id, 'expiresAt', made.expires_at);
end $$;

create function public.family_revoke_invite(p_actor uuid, p_household uuid, p_invite uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform app_private.require((app_private.enter(p_actor, p_household)).role = 'owner', 'FORBIDDEN');
  update app_private.invites set revoked_at = now()
    where id = p_invite and household_id = p_household and used_at is null and revoked_at is null;
end $$;

/* Returns {"code": ...} instead of raising, because raising would also forget the failed attempt. */
create function public.family_join(p_actor uuid, p_code_digest bytea) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare invite app_private.invites;
begin
  perform 1 from app_private.profiles where user_id = p_actor for update;
  if not found then return jsonb_build_object('code', 'ALIAS_REQUIRED'); end if;
  if exists (select 1 from app_private.memberships where user_id = p_actor and state = 'active') then
    return jsonb_build_object('code', 'ALREADY_MEMBER');
  end if;
  delete from app_private.join_attempts where attempted_at < now() - interval '1 hour';
  if (select count(*) >= 5 from app_private.join_attempts where user_id = p_actor) then
    return jsonb_build_object('code', 'RATE_LIMITED');
  end if;
  insert into app_private.join_attempts (user_id) values (p_actor);

  -- Find the household, take its lock, then look at the invite again: another person may have just used it.
  select * into invite from app_private.invites where code_digest = p_code_digest;
  perform 1 from app_private.households where id = invite.household_id for update;
  select * into invite from app_private.invites
    where code_digest = p_code_digest and used_at is null and revoked_at is null and expires_at > now();
  if invite.id is null then return jsonb_build_object('code', 'INVITE_INVALID'); end if;
  if (select count(*) >= 5 from app_private.memberships where household_id = invite.household_id and state = 'active') then
    return jsonb_build_object('code', 'HOUSEHOLD_FULL');
  end if;
  update app_private.invites set used_at = now() where id = invite.id;
  perform app_private.add_member(invite.household_id, p_actor, 'member');
  return public.family_me(p_actor);
end $$;

create function public.family_remove_member(p_actor uuid, p_household uuid, p_member uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare target app_private.memberships;
begin
  perform app_private.require((app_private.enter(p_actor, p_household)).role = 'owner', 'FORBIDDEN');
  select * into target from app_private.memberships where household_id = p_household and id = p_member and state = 'active';
  perform app_private.require(target.id is not null, 'NOT_FOUND');
  perform app_private.require(target.role <> 'owner', 'TRANSFER_REQUIRED');
  perform app_private.end_membership(target, 'removed');
end $$;

/* The owner can only leave last, which erases the household. */
create function public.family_leave(p_actor uuid, p_household uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare me app_private.memberships := app_private.enter(p_actor, p_household);
begin
  if me.role <> 'owner' then
    perform app_private.end_membership(me, 'left');
    return;
  end if;
  perform app_private.require((select count(*) = 1 from app_private.memberships
    where household_id = p_household and state = 'active'), 'TRANSFER_REQUIRED');
  delete from app_private.households where id = p_household;
end $$;

/* Each change stands alone: one refused change does not stop the others. */
create function public.family_push(p_actor uuid, p_household uuid, p_mutations jsonb) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  me app_private.memberships := app_private.enter(p_actor, p_household);
  m jsonb; results jsonb := '[]'; done app_private.applied_mutations;
  v_mutation uuid; v_hash bytea; v_value jsonb; v_base bigint; v_version bigint; v_code text;
begin
  perform app_private.require(jsonb_typeof(p_mutations) = 'array' and jsonb_array_length(p_mutations) between 1 and 50, 'INVALID_INPUT');
  delete from app_private.applied_mutations where applied_at < now() - interval '7 days';
  for m in select * from jsonb_array_elements(p_mutations) loop
    v_code := null;
    begin
      perform app_private.require_fields(m, array['mutationId', 'entity', 'operation', 'id', 'baseVersion', 'value']);
      v_mutation := (m ->> 'mutationId')::uuid;
      perform app_private.require(v_mutation is not null and m ->> 'id' is not null, 'INVALID_INPUT');
      v_hash := sha256(convert_to(m::text, 'UTF8'));
      select * into done from app_private.applied_mutations where membership_id = me.id and mutation_id = v_mutation;
      if done.mutation_id is not null then
        perform app_private.require(done.request_hash = v_hash, 'IDEMPOTENCY_CONFLICT');
        results := results || jsonb_build_object('mutationId', v_mutation, 'status', 'replayed', 'version', done.version);
        continue;
      end if;
      v_base := (m ->> 'baseVersion')::bigint;
      perform app_private.require(v_base >= 0 and m ->> 'operation' in ('upsert', 'delete'), 'INVALID_INPUT');
      v_value := case when m ->> 'operation' = 'upsert' then m -> 'value' end;
      perform app_private.require((m ->> 'operation' = 'delete') = (v_value is null), 'INVALID_INPUT');
      case m ->> 'entity'
        when 'transaction' then v_version := app_private.change_transaction(me, (m ->> 'id')::uuid, v_base, v_value);
        when 'category' then v_version := app_private.change_category(me, (m ->> 'id')::uuid, v_base, v_value);
        when 'budget' then v_version := app_private.change_budget(me, m ->> 'id', v_base, v_value);
        else perform app_private.fail('INVALID_INPUT');
      end case;
      insert into app_private.applied_mutations values (me.id, v_mutation, v_hash, v_version);
      results := results || jsonb_build_object('mutationId', v_mutation, 'status', 'applied', 'version', v_version);
    exception
      when raise_exception then v_code := sqlerrm;
      when check_violation then v_code := 'INVALID_LABEL';
      -- Never pass on PostgreSQL's own message: it can quote what was sent.
      when data_exception or integrity_constraint_violation then v_code := 'INVALID_INPUT';
    end;
    if v_code is not null then
      results := results || jsonb_build_object('mutationId', m -> 'mutationId', 'status',
        case when v_code = 'VERSION_CONFLICT' then 'conflict' else 'rejected' end, 'code', v_code);
    end if;
  end loop;
  return jsonb_build_object('results', results);
end $$;

/* Everything that changed after p_cursor, oldest change first. 0 gives the whole household. */
create function public.family_pull(p_actor uuid, p_household uuid, p_cursor bigint, p_limit integer default 100) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare head bigint; changes jsonb; next_cursor bigint;
begin
  -- A shared lock: everything counted in "head" is finished and visible.
  select sync_seq into head from app_private.households where id = p_household for share;
  perform app_private.require(exists (select 1 from app_private.memberships
    where household_id = p_household and user_id = p_actor and state = 'active'), 'NOT_FOUND');
  perform app_private.require(p_cursor >= 0 and p_limit between 1 and 200, 'INVALID_INPUT');
  perform app_private.require(p_cursor <= head, 'CURSOR_AHEAD');
  select jsonb_agg(jsonb_strip_nulls(jsonb_build_object('seq', c.seq::text, 'entity', c.entity, 'id', c.key,
      'op', case when c.deleted then 'delete' else 'upsert' end,
      'value', case when c.deleted then null else case c.entity
        when 'household' then (select jsonb_build_object('name', name) from app_private.households where id = p_household)
        when 'member' then (select jsonb_build_object('alias', p.alias, 'role', x.role, 'joinedAt', x.joined_at)
          from app_private.memberships x join app_private.profiles p using (user_id) where x.id = c.key::uuid)
        when 'category' then (select jsonb_build_object('name', name, 'seedCode', seed_code, 'archived', archived_at is not null, 'version', version)
          from app_private.shared_categories where household_id = p_household and id = c.key::uuid)
        when 'budget' then (select jsonb_build_object('limitPaise', limit_paise, 'version', version) from app_private.shared_budgets
          where household_id = p_household and category_id = split_part(c.key, ':', 1)::uuid
            and month = (split_part(c.key, ':', 2) || '-01')::date)
        else (select jsonb_build_object('payerMemberId', payer_membership_id, 'kind', kind, 'amountPaise', amount_paise,
            'reportDate', report_date, 'label', label, 'categoryId', category_id, 'forWhom', for_whom, 'refundOfId', refund_of_id, 'version', version)
          from app_private.shared_transactions where household_id = p_household and id = c.key::uuid)
      end end)) order by c.seq), max(c.seq)
    into changes, next_cursor
    from (select * from app_private.changes where household_id = p_household and seq > p_cursor order by seq limit p_limit) c;
  next_cursor := coalesce(next_cursor, head);
  return jsonb_build_object('changes', coalesce(changes, '[]'), 'nextCursor', next_cursor::text, 'hasMore', next_cursor < head, 'head', head::text);
end $$;

do $$
declare f regprocedure;
begin
  for f in select p.oid::regprocedure from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where (n.nspname = 'public' and p.proname like 'family\_%') or n.nspname = 'app_private' loop
    execute format('revoke all on function %s from public, anon, authenticated', f);
    if f::text like 'family\_%' or f::text like 'public.%' then execute format('grant execute on function %s to service_role', f); end if;
  end loop;
end $$;
