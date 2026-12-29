"""Check exported development ledger schemas; not a Room/SQLCipher device test.

Uses synthetic in-memory SQLite DDL only. Never opens an app database.
"""
from pathlib import Path
import hashlib
import json
import re
import sqlite3

ROOT = Path(__file__).resolve().parents[2]
path = ROOT / "android/core-data/schemas/dev.expensetracker.prototype.data.ledger.LocalLedgerDatabase/1.json"
assert hashlib.sha256(path.read_bytes()).hexdigest() == "2eaa0da4656cf19c803f6f2dbc53c41a29cf41020615f5f0791a59cd2e6861b3", "Preserve the committed v1 export"
schema = json.loads(path.read_text(encoding="utf-8"))["database"]
assert schema["version"] == 1
expected = {
    "account_alias": "id institutionCode instrumentType maskedSuffix userLabel state createdAt",
    "personal_category": "id seedCode name archivedAt",
    "personal_budget": "categoryId month limitPaise updatedAt",
    "local_transaction": "id accountId amountPaise kind reportDate occurredAt observedAt dateSource merchantLabel categoryId beneficiaryLabel localReferenceDigest confidence reasonCode status refundOfId localVersion sharedId shareVersion shareState createdAt updatedAt",
    "capture_observation": "fingerprint transactionId source templateId parserVersion observedAt institutionCode outcome reasonCode",
}
entities = {entity["tableName"]: entity for entity in schema["entities"]}
assert entities.keys() == expected.keys(), "Unreviewed table change"
for table, names in expected.items():
    assert {field["columnName"] for field in entities[table]["fields"]} == set(names.split()), f"Unreviewed fields: {table}"
for table, amount in (("local_transaction", "amountPaise"), ("personal_budget", "limitPaise")):
    field = next(field for field in entities[table]["fields"] if field["columnName"] == amount)
    assert field["affinity"] == "INTEGER" and field["notNull"], "Amounts must remain integer paise"
assert entities["personal_budget"]["primaryKey"]["columnNames"] == ["categoryId", "month"]
assert entities["capture_observation"]["primaryKey"]["columnNames"] == ["fingerprint"]
assert len(entities["local_transaction"]["foreignKeys"]) == 3
assert len(entities["personal_budget"]["foreignKeys"]) == 1
assert len(entities["capture_observation"]["foreignKeys"]) == 1

with sqlite3.connect(":memory:") as connection:
    connection.execute("PRAGMA foreign_keys = ON")
    for table, entity in entities.items():
        connection.execute(entity["createSql"].replace("${TABLE_NAME}", table))
        for index in entity.get("indices", []):
            connection.execute(index["createSql"].replace("${TABLE_NAME}", table))
    assert connection.execute("PRAGMA foreign_key_check").fetchall() == []
# Preserve historical exports. Never synthesize them from current production DDL.
v2_path = path.with_name("2.json")
assert v2_path.is_file(), "Generate and review Room schema 2.json before integration validation"
assert hashlib.sha256(v2_path.read_bytes()).hexdigest() == "067aabdd73eff08f8e945b50e8cd962922a987b3be3aaa6d42aecbdfad9c502f", "Preserve the committed v2 export"
v2 = json.loads(v2_path.read_text(encoding="utf-8"))["database"]
assert v2["version"] == 2
v2_expected = expected | {
    "merchant_rule": "id merchantKey accountId categoryId updatedAt",
    "sharing_rule": "id householdId merchantKey accountId householdCategoryId enabled confirmedAt",
    "correction_undo": "operationId payload createdAt expiresAt",
    "coverage_check": "id accountId fromDate toDate statementDigest rowCount matchedCount newCount unresolvedCount confirmedAt",
}
v2_entities = {entity["tableName"]: entity for entity in v2["entities"]}
assert v2_entities.keys() == v2_expected.keys(), "Expected exactly nine local tables; cache/outbox remain pending"
for table, names in v2_expected.items():
    assert {field["columnName"] for field in v2_entities[table]["fields"]} == set(names.split()), f"Unreviewed v2 fields: {table}"
for table in expected:
    assert v2_entities[table] == entities[table], f"Additive migration must preserve v1 table: {table}"
for table, columns in {
    "local_transaction": "amountPaise localVersion shareVersion",
    "personal_budget": "limitPaise",
    "capture_observation": "parserVersion",
    "sharing_rule": "enabled",
    "coverage_check": "rowCount matchedCount newCount unresolvedCount",
}.items():
    fields = {field["columnName"]: field for field in v2_entities[table]["fields"]}
    for column in columns.split():
        assert fields[column]["affinity"] == "INTEGER", f"Integer storage required: {table}.{column}"
        assert fields[column].get("notNull", False) == (column != "shareVersion")
for table, primary_key in {
    "merchant_rule": "id", "sharing_rule": "id", "correction_undo": "operationId", "coverage_check": "id",
}.items():
    assert v2_entities[table]["primaryKey"]["columnNames"] == [primary_key]
    assert not v2_entities[table]["primaryKey"].get("autoGenerate", False)
for table, expected_fks in {
    "merchant_rule": {("accountId", "account_alias", "id"), ("categoryId", "personal_category", "id")},
    "sharing_rule": {("accountId", "account_alias", "id")},
    "correction_undo": set(),
    "coverage_check": {("accountId", "account_alias", "id")},
}.items():
    fks = v2_entities[table].get("foreignKeys", [])
    assert {(fk["columns"][0], fk["table"], fk["referencedColumns"][0]) for fk in fks} == expected_fks
    assert all(len(fk["columns"]) == len(fk["referencedColumns"]) == 1 for fk in fks)
    assert all(fk["onDelete"] == fk["onUpdate"] == "NO ACTION" for fk in fks)
    for column, _, _ in expected_fks:
        assert any(index["columnNames"][0] == column for index in v2_entities[table].get("indices", [])), f"Unindexed join: {table}.{column}"
for table, nullable in {
    "merchant_rule": {"accountId"}, "sharing_rule": {"merchantKey", "accountId"},
    "correction_undo": set(), "coverage_check": {"confirmedAt"},
}.items():
    for field in v2_entities[table]["fields"]:
        column = field["columnName"]
        assert field.get("notNull", False) == (column not in nullable), f"Unexpected nullability: {table}.{column}"
        if column not in {"enabled", "rowCount", "matchedCount", "newCount", "unresolvedCount"}:
            assert field["affinity"] == "TEXT", f"Expected normalized TEXT: {table}.{column}"
assert next(field for field in v2_entities["sharing_rule"]["fields"] if field["columnName"] == "enabled")["defaultValue"] == "0"
assert any(index["columnNames"] == ["householdId", "enabled"] for index in v2_entities["sharing_rule"].get("indices", []))
assert any(index["columnNames"][0] == "expiresAt" for index in v2_entities["correction_undo"].get("indices", []))
assert any(index["columnNames"] == ["merchantKey", "accountId"] and index["unique"]
           for index in v2_entities["merchant_rule"].get("indices", []))
with sqlite3.connect(":memory:") as connection:
    connection.execute("PRAGMA foreign_keys = ON")
    for table, entity in v2_entities.items():
        connection.execute(entity["createSql"].replace("${TABLE_NAME}", table))
        for index in entity.get("indices", []):
            connection.execute(index["createSql"].replace("${TABLE_NAME}", table))
    assert connection.execute("PRAGMA foreign_key_check").fetchall() == []
# The verifier generates 3.json via KSP after source integration; missing means failure.
v3_path = path.with_name("3.json")
assert v3_path.is_file(), "Generate and review Room schema 3.json before integration validation"
assert hashlib.sha256(v3_path.read_bytes()).hexdigest() == "283be8a415a901bc5c78ed0440c7f985946b2c23f73f4c654aa7416ee3a238eb", "Preserve the committed v3 export"
v3 = json.loads(v3_path.read_text(encoding="utf-8"))["database"]
assert v3["version"] == 3
v3_expected = v2_expected | {
    "local_settings": "id liveSmsOptIn historyOptIn notificationsOptIn capturePaused selectedPacks sourceHealth localLockEnabled historyScan lastCheckAt",
    "budget_alerts": "scope categoryId month threshold emittedAt",
}
v3_entities = {entity["tableName"]: entity for entity in v3["entities"]}
assert v3_entities.keys() == v3_expected.keys(), "Expected exactly eleven local tables; full product schema remains pending"
for table, names in v3_expected.items():
    assert {field["columnName"] for field in v3_entities[table]["fields"]} == set(names.split()), f"Unreviewed v3 fields: {table}"
for table in v2_expected:
    assert v3_entities[table] == v2_entities[table], f"Additive migration must preserve v2 table: {table}"
settings = v3_entities["local_settings"]
alerts = v3_entities["budget_alerts"]
assert settings["primaryKey"]["columnNames"] == ["id"]
assert alerts["primaryKey"]["columnNames"] == ["scope", "categoryId", "month", "threshold"]
for entity in (settings, alerts):
    assert not entity["primaryKey"].get("autoGenerate", False)
    assert entity.get("foreignKeys", []) == [], "No FK to personal-only categories or invented cloud caches"
for table, integer_columns, nullable in (
    ("local_settings", {"id", "liveSmsOptIn", "historyOptIn", "notificationsOptIn", "capturePaused", "localLockEnabled"}, {"historyScan", "lastCheckAt"}),
    ("budget_alerts", {"threshold"}, set()),
):
    for field in v3_entities[table]["fields"]:
        column = field["columnName"]
        assert field["affinity"] == ("INTEGER" if column in integer_columns else "TEXT"), f"Unexpected affinity: {table}.{column}"
        assert field.get("notNull", False) == (column not in nullable), f"Unexpected nullability: {table}.{column}"
        if column in {"liveSmsOptIn", "historyOptIn", "notificationsOptIn", "capturePaused"}:
            assert field["defaultValue"] == "0", f"Capture flags must default off: {column}"
        if column == "localLockEnabled":
            assert field.get("defaultValue") in (None, "undefined"), "Lock choice must come from actual device state"
with sqlite3.connect(":memory:") as connection:
    connection.execute("PRAGMA foreign_keys = ON")
    for table, entity in v3_entities.items():
        connection.execute(entity["createSql"].replace("${TABLE_NAME}", table))
        for index in entity.get("indices", []):
            connection.execute(index["createSql"].replace("${TABLE_NAME}", table))
    assert connection.execute("PRAGMA foreign_key_check").fetchall() == []
    for table in ("local_settings", "budget_alerts"):
        info = connection.execute(f"PRAGMA table_info({table})").fetchall()
        assert all(row[3] == 1 for row in info if row[5] > 0), f"Non-null primary key required: {table}"
v4_path = path.with_name("4.json")
assert v4_path.is_file(), "Generate and review Room schema 4.json before integration validation"
assert hashlib.sha256(v4_path.read_bytes()).hexdigest() == "3952de8bb4573914986f3ebd7994d9a3112eba42757658d97d68dba0f640594b", "Preserve the committed v4 export"
v4 = json.loads(v4_path.read_text(encoding="utf-8"))["database"]
assert v4["version"] == 4
v4_entities = {entity["tableName"]: entity for entity in v4["entities"]}
assert v4_entities.keys() == v3_expected.keys() | {"repeating_entry"}, "Unreviewed v4 table"
for table in v3_expected:
    assert v4_entities[table] == v3_entities[table], f"Additive migration must preserve v3 table: {table}"
repeating = v4_entities["repeating_entry"]
fields = {field["columnName"]: field for field in repeating["fields"]}
assert fields.keys() == set("id amountPaise label categoryId dayOfMonth nextMonth localVersion createdAt updatedAt".split())
assert repeating["primaryKey"]["columnNames"] == ["id"]
for column, field in fields.items():
    integer = column in {"amountPaise", "dayOfMonth", "localVersion"}
    assert field["affinity"] == ("INTEGER" if integer else "TEXT"), f"Unexpected affinity: {column}"
    assert field.get("notNull", False) == (column != "label"), f"Unexpected nullability: {column}"
assert [(fk["columns"], fk["table"], fk["onDelete"]) for fk in repeating["foreignKeys"]] == [(["categoryId"], "personal_category", "NO ACTION")]
with sqlite3.connect(":memory:") as connection:
    connection.execute("PRAGMA foreign_keys = ON")
    for table, entity in v4_entities.items():
        connection.execute(entity["createSql"].replace("${TABLE_NAME}", table))
        for index in entity.get("indices", []):
            connection.execute(index["createSql"].replace("${TABLE_NAME}", table))
    assert connection.execute("PRAGMA foreign_key_check").fetchall() == []
v5_path = path.with_name("5.json")
assert v5_path.is_file(), "Generate and review Room schema 5.json before integration validation"
v5 = json.loads(v5_path.read_text(encoding="utf-8"))["database"]
assert v5["version"] == 5
v5_entities = {entity["tableName"]: entity for entity in v5["entities"]}
family = {
    "family_household": ("id name role memberId cursor", {"cursor"}, set()),
    "family_member": ("id alias role", set(), set()),
    "family_category": ("id name seedCode archived version", {"archived", "version"}, {"seedCode"}),
    "family_budget": ("categoryId month limitPaise version", {"limitPaise", "version"}, set()),
    "family_transaction": ("id payerMemberId kind amountPaise reportDate label categoryId forWhom refundOfId version",
                           {"amountPaise", "version"}, {"label", "forWhom", "refundOfId"}),
    "family_outbox": ("position mutationId entity itemKey value baseVersion refusal", {"position", "baseVersion"},
                      {"value", "baseVersion", "refusal"}),
}
assert v5_entities.keys() == v4_entities.keys() | family.keys(), "Unreviewed v5 table"
for table in v4_entities:
    assert v5_entities[table] == v4_entities[table], f"Additive migration must preserve v4 table: {table}"
for table, (names, integers, nullable) in family.items():
    fields = {field["columnName"]: field for field in v5_entities[table]["fields"]}
    assert fields.keys() == set(names.split()), f"Unreviewed v5 fields: {table}"
    for column, field in fields.items():
        assert field["affinity"] == ("INTEGER" if column in integers else "TEXT"), f"Unexpected affinity: {table}.{column}"
        assert field.get("notNull", False) == (column not in nullable), f"Unexpected nullability: {table}.{column}"
    assert v5_entities[table].get("foreignKeys", []) == [], "The household copy must not depend on arrival order"

# The hand-written upgrade must give exactly the tables of a new install, column for column and index for index.
source = (ROOT / "android/core-data/src/main/kotlin/dev/expensetracker/prototype/data/ledger/LedgerMigrations.kt").read_text(encoding="utf-8")
upgrade = source[source.index("FROM_4_TO_5"):source.index("FROM_3_TO_4")]
statements = [a or b for a, b in re.findall(r'db\.execSQL\((?:"""(.*?)"""|"(.*?)")\)', upgrade, re.S)]
def shape(connection, table):
    indexes = connection.execute(f"SELECT name, \"unique\", origin FROM pragma_index_list('{table}') ORDER BY name").fetchall()
    return (connection.execute(f"SELECT name, type, \"notnull\", dflt_value, pk FROM pragma_table_info('{table}')").fetchall(),
            [(index, connection.execute(f"SELECT name FROM pragma_index_info('{index[0]}')").fetchall()) for index in indexes],
            "AUTOINCREMENT" in connection.execute("SELECT sql FROM sqlite_master WHERE name = ?", (table,)).fetchone()[0])
with sqlite3.connect(":memory:") as fresh, sqlite3.connect(":memory:") as upgraded:
    for statement in statements:
        upgraded.execute(statement)
    for table in family:
        fresh.execute(v5_entities[table]["createSql"].replace("${TABLE_NAME}", table))
        for index in v5_entities[table].get("indices", []):
            fresh.execute(index["createSql"].replace("${TABLE_NAME}", table))
        assert shape(fresh, table) == shape(upgraded, table), f"The upgrade differs from a new install: {table}"
print("Exported v1 to v5 Room schema checks passed; native Android encryption, migrations and runtime callbacks/triggers remain separate.")
