# Flyway 账本表（flyway_schema_history）字段说明

> 目的：让第一次接触 Flyway 的同事，能看懂数据库里那张 `flyway_schema_history` 表到底是什么、每个字段是什么意思。**不需要记原理，照着用即可。**

---

## 一句话理解这张表

它就是一本**「数据库改动账本」**。每次通过 Flyway 改一次表结构，就自动记一行账。

- 你**平时不用去改它、不用手动写它** —— Flyway 会自动读写。
- 你只需要**会看它**，用来回答两个问题：
  1. 「数据库现在跑到第几个版本了？」
  2. 「哪次改动成功、哪次失败了？」

---

## 10 个字段速查（哪个要记、哪个不用管）

| 字段 | 通俗含义 | 你要不要管 |
|---|---|---|
| `installed_rank` | 第几条记录（流水号，1 开始递增） | 不用管，自动的 |
| `version` | **版本号**（对应文件名 V 后面的数字） | ✅ 重点看 |
| `description` | 描述（文件名里 `__` 后面那段） | 扫一眼即可 |
| `type` | 类型：`BASELINE`（基线）/ `SQL`（普通脚本） | 了解一下 |
| `script` | 对应的脚本文件名 | 扫一眼即可 |
| `checksum` | 脚本"指纹"，用来防篡改 | 不用管，自动的 |
| `installed_by` | **谁执行的**（连接库用的账号） | 出了事看这个 |
| `installed_on` | **执行时间** | 出了事看这个 |
| `execution_time` | 跑了多少毫秒 | 不用管 |
| `success` | **成功没**（true 成功 / false 失败） | ✅ 重点看 |

**结论：平时真正要看的就 3 个 —— `version`、`success`、`installed_on`（加上出事时看 `installed_by`）。其余都是 Flyway 自动维护的。**

---

## 每个字段是什么意思（配实际例子）

下面用我们 B 机当前的真实数据举例（账本表里现在有 2 行）：

### 第 1 行：基线

```
installed_rank = 1
version        = '1'
description    = '<< Flyway Baseline >>'
type           = 'BASELINE'
script         = '<< Flyway Baseline >>'
checksum       = (空)
installed_by   = 'db_migrate'
installed_on   = 2026-12-24 07:17:04
execution_time = 0
success        = true
```

**怎么读**：这是"打基线"那次 —— 把原本已有的 47 张表标记成「版本 1」，用 `db_migrate` 账号做的，成功。

### 第 2 行：种子数据迁移

```
installed_rank = 2
version        = '2'
description    = 'seed reference data'
type           = 'SQL'
script         = 'V2__seed_reference_data.sql'
checksum       = 950535242
installed_by   = 'yushou'
installed_on   = 2026-12-24 15:45:47
execution_time = 652
success        = true
```

**怎么读**：执行了 `V2__seed_reference_data.sql`（种入权限、租户、角色等），用 `yushou` 账号做的，跑了 0.65 秒，成功。

---

## 字段值从哪里来（记住这几句就行）

| 字段 | 值从哪来 |
|---|---|
| `version` / `description` / `script` | 来自**迁移文件名**（如 `V2__seed_reference_data.sql`） |
| `checksum` | Flyway **自动算**（从脚本内容） |
| `installed_by` | 你**连库的账号** |
| `installed_on` / `execution_time` | Flyway **自动记录** |
| `success` | Flyway **自动判断** |

**一句话：你唯一"贡献"给这张表的，就是迁移文件名；其余全是 Flyway 自动填。**

---

## 三个最容易踩的坑

1. **`checksum` 变了 = 脚本被人改过**。
   谁改过已经执行过的脚本，Flyway 下次启动会报错拒绝。所以铁律是：**改表 = 新建 `V3__xxx.sql`，绝不去改已经跑过的 `V1`、`V2`**。

2. **`success = false` 的后果**。
   如果某次迁移 SQL 写错导致失败，这行会记 `false`，而且 Flyway 会**中止**，不让后面的版本继续跑 —— 这时要先把失败那行修掉（或走 repair 流程），不是删行就完事。

3. **`version` 是字符串不是数字**。
   存的是 `'1'`、`'2'` 带引号，别当数字去比较。

---

## 日常怎么查这张表

在 pgAdmin 里，右键数据库 `yushou` → **查询工具（Query Tool）**，执行：

```sql
SELECT installed_rank, version, description, type, success, installed_by, installed_on
FROM flyway_schema_history
ORDER BY installed_rank;
```

就能看到完整的改动历史。想看"数据库现在到哪个版本了"，就看最后一行 `version`。

---

## 附：和《数据库变更操作指南》的关系

- 这张表是 Flyway **自动产生的**。
- 你要做的只是（见《数据库变更操作指南》）：改表时**新建 `V3__xxx.sql`** 放进 `db/migration/`，Flyway 就会自动执行 + 自动往这张表记一行。
- 本文档只负责帮你**看懂这张表长什么样**，操作流程以《数据库变更操作指南》为准。
