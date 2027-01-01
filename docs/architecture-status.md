# 架构符合性与后续工作

[工程导航](README.md) · [项目级架构合同](architecture.md) · [分版本验证记录](verification.md)

**核对基线为 `godmode-pro@5de41e74`。** 本页记录生产源码与合同的差异。静态核对范围为入口、调用路径和显式依赖，不覆盖反射、全部设备时序或性能。下表中的设计目标不代表重构已交付。

## 已有基础与证据边界

| 合同范围 | 当前落点 | 仍须区分的证据 |
| --- | --- | --- |
| 第 1–3 节，部署与接入 | [SystemEntry](../app/src/main/java/com/firesahc/xposed/godmodepro/inject/SystemEntry.java)、[TargetEntry](../app/src/main/java/com/firesahc/xposed/godmodepro/inject/TargetEntry.java)、[Authority](../app/src/main/java/com/firesahc/xposed/godmodepro/authority/Authority.java) 分别处理接入、授权与登记 | 真机进程死亡、首次解锁和重新登记须按设备单独验收 |
| 第 4–5 节，规则与执行 | [统一规则模型](unified-rule-model.md)、[RuleIndex](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/execution/RuleIndex.java)、[WindowBinding](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/WindowBinding.java) 已有两级定位与两阶段执行。A01–A03 补齐列表边界、观察资格和过期计划保护 | A02 宿主同值写入和 A03 观察期间换绑的新增 Android 断言仅编译打包 |
| 第 6–10 节，编辑、提交与资源 | [编辑协议](editor-protocol.md) 记录当前分工。A04–A06 已处理准入、撤销归属和回执。管理变更与编辑提交沿两条路径分发 | JVM 决策用例不能代替 Binder 断连、重授、复位失败和多目标投递实测 |
| 第 11 节，诊断 | [日志合同](logging.md) 已接入三域采集与管理端写入。A07 限定导出清理时机 | 系统选择器、取消与真实文档提供方行为仍需单独验证 |
| 第 12–14 节，依赖与验证 | [verify.py](../scripts/verify.py) 已检查 Xposed、Compose、规则包 Android 引用、诊断边界与打包条件 | 尚未完整约束运行时核心的单向依赖、公共 IPC 到存储的反向依赖和编辑协议语义 |

A01–A07 的对应版本、测试数量和未覆盖项见[验证记录](verification.md)。历史版本的真机结果不能替代新改动的回归。

## A08 至 A12

本轮审查编号 A09 指编辑协议。历史设计名 **A09-2** 专指[信息流操作对象映射](unified-rule-model.md)，该设计继续有效。

| 编号及性质 | 当前证据与影响 | 关闭条件 |
| --- | --- | --- |
| A08 已确认的提示缺陷 | [导入决策](rule-transfer.md#导入目标)保留本地 UUID，但 [RuleTransferScreen](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/RuleTransferScreen.kt) 用归档规则查重叠集合。未发现该路径写错本地规则 | 规划、事务校验与提示共用实际目标，勾选仍保留归档身份。验证异 UUID 同行为、仅开关变化、合并跳过、应用汇总和单条提示 |
| A09 协议分散 | [EditorCommands](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorCommands.java) 生成的普通 `condition:` 缺少选区 ID，识别候选用版本与位置，操作与范围用选区 ID。页面字段和部分提示严重程度由多处解释。尚无旧输入错投的设备复现 | 按命令族核对生产与消费，明确旧选区、缺字段、拒绝、取消和迟到结果。协议往返及错误输入可测，目标端仍独立复核授权 |
| A10 目标端职责交叉 | [TargetEditor](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/editor/TargetEditor.java) 兼顾命令解析、导航、候选和 Bundle 组装。[EditSession](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/EditSession.java) 持有已确认实例与草稿。两组状态各有用途 | 协议解析与页面映射可独立验证。取消保留原条件，映射不额外扫描窗口，不复制匹配器，整卡仍复验基准与目标 |
| A11 管理端协调集中 | [EditorService](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorService.java) 同时处理配置、入口、服务、调度与选图。各等待预算存在叠加风险，尚无稳定超时复现 | 设置和系统入口变化不牵动命令调度。验证手选、切换、选图返回、超时、销毁和旧回包，保持同一会话所有者与串行释放顺序 |
| A12 源码依赖偏差 | [ControlClient](../app/src/main/java/com/firesahc/xposed/godmodepro/ipc/ControlClient.java) 直接使用 RuleManager、DiagnosticRuntime，并压缩附图。storage 和 diagnostics.core 又使用 IPC 接口 | 公共协议不依赖管理端存储和诊断运行实现。跨包传输资源保持最小可见性，附图失败不重放规则提交，新增边界有自动检查 |

另有 `manager ↔ manager.overlay` 和 `manager.overlay ↔ manager.tile` 的显式引用。结合 A11 检查入口与配置归属，Android 显式组件启动单独评估。包级双向引用不能证明存在运行时死锁。

## 收敛顺序与维护

1. 先固化已满足的运行时核心依赖，补充现状反例测试。A08 可独立修复。
2. A12 先界定管理端控制与图片处理，A09 随后按命令族贯通编码、解析、页面状态与回执。保留现有 V8 语义，若需改变强制字段则先评估升级。
3. A10 与 A11 依托已明确的协议分别优化目标端和管理端。先处理无状态映射、入口与设置，再改动生命周期。是否新建类由实际依赖决定。
4. 变更后更新基线、差距、回归证据及未验收场景。相关提交应能按职责回退。仅移动文件、构建成功或更新合同均不足以关闭问题。
