# 架构符合性与后续工作

[工程导航](README.md) · [项目级架构合同](architecture.md) · [分版本验证记录](verification.md)

**Schema 8 与 V12 的改动以 `godmode-pro@cb105e28` 为起点。** 早期偏差表沿用各自的核对版本。 本页记录生产源码与合同的差异。静态核对范围为入口、调用路径和显式依赖，不覆盖反射、全部设备时序或性能。下表中的设计目标不代表重构已交付。

## 已有基础与证据边界

| 合同范围 | 当前落点 | 仍须区分的证据 |
| --- | --- | --- |
| 第 1–3 节，部署与接入 | [SystemEntry](../app/src/main/java/com/firesahc/xposed/godmodepro/inject/SystemEntry.java)、[TargetEntry](../app/src/main/java/com/firesahc/xposed/godmodepro/inject/TargetEntry.java)、[Authority](../app/src/main/java/com/firesahc/xposed/godmodepro/authority/Authority.java) 分别处理接入、授权与登记 | 真机进程死亡、首次解锁和重新登记须按设备单独验收 |
| 第 4–5 节，规则与执行 | [统一规则模型](unified-rule-model.md)、[RuleIndex](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/execution/RuleIndex.java)、[WindowBinding](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/WindowBinding.java) 已有两级定位与两阶段执行。A01–A03 补齐列表边界、观察资格和过期计划保护 | A02 宿主同值写入和 A03 观察期间换绑的新增 Android 断言仅编译打包 |
| 第 6–10 节，编辑、提交与资源 | [编辑协议](editor-protocol.md) 记录当前分工。A04–A06 已处理准入、撤销归属和回执。管理变更与编辑提交沿两条路径分发 | JVM 决策用例不能代替 Binder 断连、重授、复位失败和多目标投递实测 |
| 第 11 节，诊断 | [日志合同](logging.md) 已接入三域采集与管理端写入。A07 限定导出清理时机 | 系统选择器、取消与真实文档提供方行为仍需单独验证 |
| 第 12–14 节，依赖与验证 | [verify.py](../scripts/verify.py) 已检查 Xposed、Compose、规则包 Android 引用、诊断边界与打包条件 | 新增 rule、observation、matching、execution 与公共 IPC 的显式项目依赖检查。静态扫描不能证明动态调用、资源和授权时序 |

A01–A07 的对应版本、测试数量和未覆盖项见[验证记录](verification.md)。历史版本的真机结果不能替代新改动的回归。

## Schema 8 与 V12 的符合性边界

| 范围 | 源码核对点 | 必须独立验证的行为 |
| --- | --- | --- |
| 窗口条件 | `WindowSelector.features` 统一两组窗口特征，规范排序。标题及正文按普通节点处理。参考求值与索引求值共享不同自身节点的存在性判断 | 不同语言同构输入、重复节点、不完整观察、第二组内部条件和交换顺序 |
| 关闭 | `permitsDismissal` 约束两组自身依据。`RuleIndex.Plan` 保留关闭规则 ID，`WindowBinding` 复验索引、绑定版本和同规则命中 | 规则 A 切到 B 不得沿用 A 的关闭请求。真机还需验证换窗、脱离、回调重入及关闭失败后的元素对账 |
| 编辑与存储 | `EditSession` 维护证据槽位，V12 同步三端。Schema 8 使用独立私库，旧库保留且不参与加载 | 真机核对零特征范围确认、特征替换和失效、选图与预览恢复、旧协议拒绝，以及升级后新旧库存储隔离 |

Debug 762 通过 391 项 JVM 测试和本地完整验证。Android 15 实机通过双特征编辑与恢复、关闭前证据变化、管理端悬浮窗、自有宿主及注入后的 Dialog 和 PopupWindow 保存、关闭、撤销检查。证据范围见[分版本验证记录](verification.md)。以下 V11 和更早结果均为历史证据。

## V11 整卡预览验收边界（历史）

2027-01-02 自有宿主与设备测试已覆盖目标扩张、普通补入、抢先捕获和单目标策略确认，详见[实测记录](verification.md#v11-整卡预览与诊断确认2027-01-02)。

- [范围预览](editor-protocol.md#整卡收起与范围预览)要求先确认目标扩张，再验证撤回后原集合能否完全恢复。分别检查新增普通卡片和新增匹配卡片。抢先保存、旧票据、换绑和撤权均不得产生新写入。带图和无图路径都要核对实际保存的收起操作。
- 滚动容器分别核对原实例延续收起和新实例首次晚命中保位。[RemovalEffectsTest](../app/src/test/java/com/firesahc/xposed/godmodepro/runtime/execution/RemovalEffectsTest.java) 只验证效果层，不覆盖 Android 布局、Binder 时序和真实列表换绑。设备结果以[分版本记录](verification.md)为准。

## A08 至 A12 复查与 V10

| 范围 | 落点与决策 | 未覆盖的验收 |
| --- | --- | --- |
| R01、R04 `68c67b17` | 读取宿主原值后核对选区与失效状态，页面协议校验窗口、序列、位置和身份。复用精准失效判断，保留未定位草稿 | Android 上同步换绑、无关行刷新、空候选和错误类型的实际返回 |
| R02 `934122ea` | [V10 授权替换](editor-protocol.md#申请与替换授权)限定同一授权版本和原登记。单看当前空闲会漏掉已建立又释放的授权。版本冲突不重放 | 真机服务快速重建、分屏手选、目标死亡与同键重新登记。版本比较不保证最新用户意图优先 |
| R03 `934122ea` | [选图恢复](editor-protocol.md#外部选图)绑定原目标和单次票据，手动恢复只保留副本。错票不消耗其他书签 | 真实系统选图、主题重建、原进程退出和跨授权恢复 |
| R05、R06 `da04da22` | 统一管理端拖动识别，测试队列屏障、失效与先到回执。保留六秒安全停止检查 | 阻塞测试只验证决策，不证明真实捕获、存储、压缩及 Binder 总耗时 |
| R07 `ce576aa0` | 检查 Kotlin 模板表达式及预览包的显式项目依赖 | 词法检查不覆盖完整语言语义和动态调用 |
| R08 `73907f2c` | 无预览字段与无效像素分别报告，沿用独立附图失败路径 | 共享内存传输、迟到回包和释放需运行 Android 测试 |

## A08 至 A12 初次实施

当时 A09 指编辑通信协议。历史设计 **A09-2** 专指[信息流操作对象映射](unified-rule-model.md)，该阶段规则编码为 Schema 7。下表区分已实施的改动与仍需在设备上验证的行为。

| 编号与提交 | 已实施的改动 | 待实测场景 |
| --- | --- | --- |
| A08 `4a5af267` | [RuleImportPlanner.Item](../app/src/main/java/com/firesahc/xposed/godmodepro/backup/RuleImportPlanner.java) 从已应用项推导写入目标，规划、事务和静态重叠提示共用。应用和单条提示按归档选择键展示 | 异 UUID 同行为启用、合并跳过、实际导入后的开关、顺序和附图 |
| A09 `6262a6c0` | 当时的 V9 协议同步切换发现与存储入口。命令绑定选区与原模式，表单绑定会话和页面，候选绑定序列与位置。目标独立复核权限。管理端检查页面身份、请求 UUID 与结构化回执 | 混合进程拒绝、输入法失焦、切换目标、旧输入、折叠期间回执、真实 Binder 断连 |
| A10 `c2cd1ce8`、`6262a6c0` | [TargetEditor](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/editor/TargetEditor.java) 保留导航、候选、观察和失效处理。[EditorPageReply](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/editor/EditorPageReply.java) 只映射已观察的值。EditSession 继续管理实例、条件、预览和草稿 | 拖动观察次数、父子候选取消、换绑及整卡双复验 |
| A11 `029355b3`、`6262a6c0` | EditorSettings 管配置，EditorEntries 管系统入口。[EditorCommands.Flight](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorCommands.java) 固定单次请求的目标、模式、代次和计时起点。保留同一串行客户端及释放顺序 | 手选、选图返回、主题重建、捕获等待期间切换、阻塞销毁。未延长安全停止阈值，阶段等待叠加仍需测量 |
| A12 `f12adadf`、`6262a6c0` | [ControlClient](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/control/ControlClient.java) 和附图处理归管理端。公共 IPC 只提供传输与协议能力。捕获后及发现服务后复核会话。附图只在确认后执行 | 共享像素迟到及重复回包、附图失败、复位失败和授权撤销竞争 |

系统入口仍有 Android 组件之间的显式启动和刷新引用。入口不得参与编辑命令调度。运行证据按环境记录在[验证记录](verification.md)，不以打包完成代替注入验收。
