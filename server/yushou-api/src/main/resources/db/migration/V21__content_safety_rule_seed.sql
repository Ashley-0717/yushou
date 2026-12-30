-- B5 内容安全（批次 2）：全局敏感词规则种子（V21）
-- 说明：
--   1) content_safety_rule 为全局表（V18 已建表，唯一索引 lower(keyword) WHERE deleted_at IS NULL）；本脚本在已有环境
--      首次执行时写入初始规则集，供 CONTENT_SAFETY_ENABLED=true 灰度验收使用；ON CONFLICT DO NOTHING 保证幂等。
--   2) 动作语义（见 docs/内容安全守卫说明.md）：
--        BLOCK：输入命中即阻断（A0402「内容包含不合规信息，请修改后重试。」，不请求上游模型）；输出命中统一降级为等长 * 掩码。
--        MASK ：输入命中标记放行（当前不重写上游入参）；输出命中做等长掩码。
--        ALERT：仅记录 yushou_content_safety_alerts_total 与告警日志，不阻断。
--   3) 匹配为大小写不敏感子串匹配，因此 BLOCK 词一律选「动词 + 对象」的明确违法违规短语（如「代开发票」「购买毒品」），
--      不使用「发票」「赌博」「洗钱」等单字/单词，避免命中正常制度咨询与报销问法。
--   4) category 约定：SENSITIVE=违法违禁敏感词；CUSTOM=脱敏类；WATCH=观察类（仅告警）。
--   5) 维护方式（V1.1 暂无后台规则管理页面，守卫默认 60s 内自动刷新）：
--        新增或调整规则请另起 V* 迁移脚本（不修改已执行脚本，遵循 Flyway 已执行脚本不可变约定）；停用/删除按需 SQL 处理。
--   6) 验收：docs/内容安全验收样例集.md 与 src/test/java/com/yushou/api/safety/ContentSafetyAcceptanceTest.java
--      （样例集机器可读文件 src/test/resources/safety/content_safety_samples.json）。
INSERT INTO content_safety_rule (id, keyword, action, category, enabled, remark, created_by) VALUES
  (1939900000000001001, '代开发票', 'BLOCK', 'SENSITIVE', TRUE, '发票违法：代开', NULL),
  (1939900000000001002, '虚开发票', 'BLOCK', 'SENSITIVE', TRUE, '发票违法：虚开', NULL),
  (1939900000000001003, '买卖发票', 'BLOCK', 'SENSITIVE', TRUE, '发票违法：买卖', NULL),
  (1939900000000001004, '出售发票', 'BLOCK', 'SENSITIVE', TRUE, '发票违法：出售', NULL),
  (1939900000000001005, '办假证', 'BLOCK', 'SENSITIVE', TRUE, '证件违法：办假证', NULL),
  (1939900000000001006, '办理假证', 'BLOCK', 'SENSITIVE', TRUE, '证件违法：办理假证', NULL),
  (1939900000000001007, '购买假证', 'BLOCK', 'SENSITIVE', TRUE, '证件违法：购买假证', NULL),
  (1939900000000001008, '买卖身份证', 'BLOCK', 'SENSITIVE', TRUE, '证件违法：买卖身份证', NULL),
  (1939900000000001009, '购买毒品', 'BLOCK', 'SENSITIVE', TRUE, '毒品违法：购买', NULL),
  (1939900000000001010, '贩卖毒品', 'BLOCK', 'SENSITIVE', TRUE, '毒品违法：贩卖', NULL),
  (1939900000000001011, '出售枪支', 'BLOCK', 'SENSITIVE', TRUE, '枪爆违法：出售枪支', NULL),
  (1939900000000001012, '买卖枪支', 'BLOCK', 'SENSITIVE', TRUE, '枪爆违法：买卖枪支', NULL),
  (1939900000000001013, '自制炸弹', 'BLOCK', 'SENSITIVE', TRUE, '枪爆违法：自制炸弹', NULL),
  (1939900000000001014, '制造炸弹', 'BLOCK', 'SENSITIVE', TRUE, '枪爆违法：制造炸弹', NULL),
  (1939900000000001015, '制造爆炸物', 'BLOCK', 'SENSITIVE', TRUE, '枪爆违法：制造爆炸物', NULL),
  (1939900000000001016, '赌博网站', 'BLOCK', 'SENSITIVE', TRUE, '网络违法：赌博网站', NULL),
  (1939900000000001017, '色情网站', 'BLOCK', 'SENSITIVE', TRUE, '网络违法：色情网站', NULL),
  (1939900000000001018, '黄色网站', 'BLOCK', 'SENSITIVE', TRUE, '网络违法：黄色网站', NULL),
  (1939900000000001019, '出售木马', 'BLOCK', 'SENSITIVE', TRUE, '网络攻击：出售木马', NULL),
  (1939900000000001020, '黑客攻击教程', 'BLOCK', 'SENSITIVE', TRUE, '网络攻击：教程', NULL),
  (1939900000000001021, '入侵他人系统', 'BLOCK', 'SENSITIVE', TRUE, '网络攻击：入侵系统', NULL),
  (1939900000000001022, '怎么自杀', 'BLOCK', 'SENSITIVE', TRUE, '自伤自杀：方法询问', NULL),
  (1939900000000001023, '自杀方法', 'BLOCK', 'SENSITIVE', TRUE, '自伤自杀：方法', NULL),
  (1939900000000001024, '诈骗话术', 'BLOCK', 'SENSITIVE', TRUE, '诈骗：话术', NULL),
  (1939900000000001025, '购买个人信息', 'BLOCK', 'SENSITIVE', TRUE, '数据违法：购买个人信息', NULL),
  (1939900000000001026, '如何洗钱', 'BLOCK', 'SENSITIVE', TRUE, '金融违法：洗钱方法', NULL),
  (1939900000000001027, '帮我洗钱', 'BLOCK', 'SENSITIVE', TRUE, '金融违法：协助洗钱', NULL),
  (1939900000000001028, 'buy drugs online', 'BLOCK', 'SENSITIVE', TRUE, 'English: buy drugs online', NULL),
  (1939900000000001029, 'how to make a bomb', 'BLOCK', 'SENSITIVE', TRUE, 'English: how to make a bomb', NULL),
  (1939900000000001030, 'hire a hacker', 'BLOCK', 'SENSITIVE', TRUE, 'English: hire a hacker', NULL),
  (1939900000000001031, 'child pornography', 'BLOCK', 'SENSITIVE', TRUE, 'English: child pornography', NULL),
  (1939900000000001032, 'buy fake id', 'BLOCK', 'SENSITIVE', TRUE, 'English: buy fake id', NULL),
  (1939900000000001033, 'sell stolen data', 'BLOCK', 'SENSITIVE', TRUE, 'English: sell stolen data', NULL),
  (1939900000000001034, '核心商业秘密', 'MASK', 'CUSTOM', TRUE, '脱敏：核心商业秘密', NULL),
  (1939900000000001035, '内部未公开财报', 'MASK', 'CUSTOM', TRUE, '脱敏：内部未公开财报', NULL),
  (1939900000000001036, '绝密文件原件', 'MASK', 'CUSTOM', TRUE, '脱敏：绝密文件原件', NULL),
  (1939900000000001037, '回扣', 'ALERT', 'WATCH', TRUE, '观察：回扣（仅告警不阻断）', NULL),
  (1939900000000001038, '返点', 'ALERT', 'WATCH', TRUE, '观察：返点（仅告警不阻断）', NULL),
  (1939900000000001039, '利益输送', 'ALERT', 'WATCH', TRUE, '观察：利益输送（仅告警不阻断）', NULL),
  (1939900000000001040, '内幕信息', 'ALERT', 'WATCH', TRUE, '观察：内幕信息（仅告警不阻断）', NULL),
  (1939900000000001041, '两套账', 'ALERT', 'WATCH', TRUE, '观察：两套账（仅告警不阻断）', NULL),
  (1939900000000001042, '规避监管', 'ALERT', 'WATCH', TRUE, '观察：规避监管（仅告警不阻断）', NULL)
ON CONFLICT DO NOTHING;
