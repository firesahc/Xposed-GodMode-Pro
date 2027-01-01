# 三进程日志系统实施计划

> 本文保留各批次的计划与交付背景。现行行为以[日志合同](logging.md)为准，待验收范围见[符合性记录](architecture-status.md)。

状态：分阶段实施中。依据：[日志系统设计](logging.md)。基线：`godmode-pro@6d494522`。本计划把设计拆成可独立验证的代码批次；除文中明确的兼容接口外，不修改规则语义、规则数据库格式或编辑授权语义。

进度：P0 `c8e2a5a8`；P1 至 P4 `ca23e8b6`；P5 和首批门禁 `48877bdd`；跨阶段修正 `df7eb597`；P6 `ede717d6`。P7 本地验证与未完成项见[验证记录](verification.md#三进程诊断日志)，阶段提交不等于设备验收通过。

## 1. 目标与非目标

### 目标

- 管理进程、`system_server` Authority 和多个目标进程共享同一结构化事件合同。
- 目标日志经过 Authority 身份校验后，异步、有界地进入管理进程。
- 管理进程成为唯一持久化所有者，并按 `manager/system/target` 分区轮转。
- 日志故障、断联、满载和磁盘失败不阻塞规则加载、保存、撤销、快照分发或宿主 View 操作。
- 管理端可以离线查询、清空和通过系统文档选择器导出脱敏诊断包。
- 先迁移现有直接日志调用，再逐步增加规则、匹配和效果埋点；每批都有独立测试和回滚边界。

### 非目标

- 不恢复旧版 `/data/misc/godmode/godmodepro.log`。
- 不把日志写入 `rules-v2.db`，不改变 `IStorageV2` 事务。
- 不接管目标应用或 `system_server` 的未捕获异常处理器。
- 不记录窗口文本、View 文本、输入内容、截图、规则原文、Binder 令牌或完整异常消息。
- 不在第一阶段实现复杂的全文搜索、远程上传或云端分析。

## 2. 实施原则

1. **先建可运行的空设施，再接入跨进程。** 第一批必须能让三个进程使用同一个 API，但没有 Writer 时是空操作或受限后备输出。
2. **先验证内存和文件语义，再扩大埋点。** 队列、轮转、损坏恢复、代次清空和优先级丢弃未通过前，不接高频匹配路径。
3. **协议追加，不破坏现有业务。** 不修改既有 `DISCOVER_V2`、`ITarget` 和 `IStorageV2` 的方法语义；日志能力在独立版本握手中协商，旧端只关闭日志。
4. **每一批只拥有一个状态责任。** 目标端负责生成与短缓存，Authority 负责身份和中转，管理端负责落盘和查询；不让两个进程共同维护同一个持久化状态。
5. **把可证明的状态写入事件。** 入队、接收、追加、同步和查询缺口分别表示，不用一个“日志成功”字段覆盖整个链路。

## 3. 推荐代码布局

新增路径均相对 `app/src/main/java/com/firesahc/xposed/godmodepro/`，测试路径相对 `app/src/test/java/`。

| 层 | 首批文件 | 职责 |
| --- | --- | --- |
| 公共诊断模型 | `diagnostics/api/DiagnosticLevel.java`、`DiagnosticRole.java`、`DiagnosticEvent.java`、`DiagnosticCodes.java`、`DiagnosticSink.java` | 纯值事件、级别、来源、稳定事件码和业务门面；不引用 Android Service、View 或 Binder |
| 公共策略与预算 | `diagnostics/core/DiagnosticPolicy.java`、`BoundedEventBuffer.java`、`EventAggregator.java`、`BatchCodec.java` | 级别门控、大小预算、状态去重、批量编码与解码；优先 JVM 测试 |
| 管理端写入 | `diagnostics/store/LogWriter.java`、`LogSegment.java`、`LogRecovery.java`、`LogQuery.java`、`LogClear.java`、`LogExport.java` | 单写者、分区文件、轮转、恢复、查询游标、代次和导出 |
| 管理端服务 | `diagnostics/service/LogIngestService.java`、`diagnostics/service/LogIngestConnection.java` | 受限 Binder 入口；只做校验和入队，不做文件 I/O |
| Authority | `authority/DiagnosticRelay.java`、`authority/DiagnosticLease.java` | 登记实例绑定、目标来源核验、系统本地事件、转发退避和槽位预算 |
| 目标端 | `inject/TargetDiagnosticClient.java`、`inject/TargetDiagnosticBuffer.java` | 进程实例来源、非阻塞入队、短连接批量上报和断联丢弃 |
| IPC | `ipc/ILogIngress.aidl`、`ipc/IDiagnosticPolicy.aidl`、`ipc/IDiagnosticPolicyCallback.aidl`、`ipc/DiagnosticProtocol.java` | 独立日志合同，不扩散到规则接口 |
| 管理 UI | `manager/diagnostics/DiagnosticModel.kt`、`DiagnosticScreen.kt`、`DiagnosticExporter.kt` | 策略、列表、健康状态、清空和 SAF 导出；通过本地门面读取 |
| 门禁与测试 | `scripts/verify-diagnostics.ps1`、`app/src/test/.../diagnostics/*` | 结构扫描、协议、预算、存储和故障测试 |

如果现有工程已有同职责类，优先在原模块内实现，不为了目录一致性搬迁业务文件。新增类不得依赖 `MainActivity` 作为初始化入口。

## 4. 分阶段交付

### P0：事件模型和空门面

**写入范围**：`diagnostics/api/**`、`diagnostics/core/DiagnosticPolicy.java`、门面安装点、纯 JVM 测试。

**实施内容**：

1. 定义 `DiagnosticEvent` 为不可变纯值对象。字段只允许整数、布尔值、受限枚举、受限别名、耗时和计数；不允许 `Throwable`、`View`、`Bundle`、Binder 或任意 `Map`。
2. 定义 `DiagnosticSink.tryEmit(EventSpec)` 和 `tryEmitImmediate(CrashSpec)`。关闭、级别不足或范围不匹配时在构造完整事件前返回。
3. 定义事件目录：启动、连接、存储、快照、编辑、匹配、效果、恢复、队列和自诊断。每个事件绑定允许字段、最低级别、聚合键和导出字段。
4. 在 `ModuleEntry`、`SystemEntry`、`TargetEntry` 和管理应用最早入口安装门面。未安装 Writer 时只使用固定后备错误码，不建立 IPC。
5. 暂时保留现有 Android Log 输出作为适配层，业务调用先迁到门面，避免第一批同时引入远程传输。

**完成条件**：

- 生产业务路径不再直接调用 Android/Xposed 日志 API，白名单之外的调用被门禁发现。
- 日志关闭时不构造消息、堆栈、资源文本或聚合键。
- 事件字段和未知事件拒绝行为有 JVM 测试。
- 规则功能输出与改造前一致。

**回滚点**：删除门面安装和调用迁移，保留未启用的诊断包，不涉及 AIDL 和存储格式。

### P1：管理进程本地写入器

**写入范围**：`diagnostics/store/**`、Manifest 中管理端内部初始化、存储 JVM 测试。

**实施内容**：

1. 实现 `LogWriter` 单线程入口，使用独立有界队列，管理、系统、目标三域分别计费。
2. 使用 `noBackupFilesDir/diagnostics/v1/`，生成 `state`、活动段和封闭段；文件名只由代次和递增段号组成。
3. 使用 UTF-8 JSON Lines，写前校验字段白名单；单行最多 4 KiB，单段 512 KiB。
4. 实现追加、刷盘、封段、轮转、期限清理、空间不足降级和坏行恢复。
5. 实现 `generation`、清空标记、崩溃续清和旧代次拒收。
6. 实现 `recordImmediateCrash` 的应急文件：固定大小、原子替换、原处理器委托、归档成功后删除。
7. 管理进程启动时安装 Writer，但不依赖 Activity 创建；未解锁或存储不可用时只保留健康计数。

**完成条件**：

- `L01`、`L02`、`L07` 的 JVM/文件模拟部分通过。
- 三个分区严格遵守 2/4/6 MiB 配额，不会互相驱逐。
- 半行、坏行、轮转中断、空间不足和清空中断可以恢复。
- Writer 失败不会抛到规则保存、UI 或服务 Binder 调用方。

**回滚点**：Writer 可切换为空实现；管理端仍可使用 logcat 后备输出，规则库不受影响。

### P2：管理端日志接收服务

**写入范围**：`ipc/ILogIngress.aidl`、`diagnostics/service/**`、Manifest service 声明、权限和协议测试。

**推荐接口**：

```aidl
interface ILogIngress {
    int offer(int schema, int generation, in byte[] batch);
    void close(int generation, long sourceWatermark);
}
```

`offer` 保持同步，但只允许做长度、身份、代次和字段范围校验，然后尝试投递有界内存队列；禁止等待文件、服务绑定、反向 IPC 或业务锁。这样可以可靠返回 `ACCEPTED/BUSY/STALE/INVALID/DISABLED`，又不会把 Binder 线程变成日志写入线程。接口不得接受路径、文件描述符、Bundle 或任意序列化对象。

**实施内容**：

1. 只接受显式 `LOG_INGEST_V1` action 和应用私有绑定权限。
2. Binder 调用现场校验调用 UID、协议、代次、批次长度、事件数、枚举和字段范围。
3. 校验通过后只投递到 `LogWriter` 入口，禁止在 Binder 线程做格式化、文件操作或回调 Authority。
4. 记录接收水位与写入水位，不把 `ACCEPTED` 解释为已落盘。

**完成条件**：

- 非本应用 UID、非法 action、越界批次、未知事件和旧代次全部被拒绝。
- 慢 Writer 不阻塞 Binder 线程，队列满时返回可诊断的 BUSY 或丢弃状态。
- 管理端回收、未打开 UI、首次解锁和服务重绑不影响规则服务。

**回滚点**：Authority 关闭日志服务发现，所有已接入进程退化到本地有界缓存。

### P3：system_server Authority 中转

**写入范围**：`ipc/IAuthority.aidl` 追加日志能力方法、`authority/DiagnosticRelay.java`、`Authority.java` 仅接线、系统侧 JVM/协议测试。

**接口迁移**：

- 在 `IAuthority` 末尾追加可选 `openDiagnostics`，不改动既有方法顺序和语义。
- 目标登记成功后，独立 `GodModePro-diagnostics` 线程协商 `ILogIngress` 和策略回调。
- 旧 Authority 不支持时，目标继续正常登记和接收规则，但本次连接不发送日志。
- Authority 根据现有 `app:PID` 登记表核验包名、UID、PID、目标 Binder 和登记代次。

**实施内容**：

1. 目标日志进入每实例队列，Authority 系统日志进入独立系统队列。
2. 每实例、每 UID、全局三层限流和容量限制，目标不能占用系统事件预算。
3. Binder 死亡时废弃旧租约和限流状态；旧实例日志不能转给新实例。
4. 绑定管理端使用独立连接和退避，不复用 `StoreConnection`、规则 worker 或 Authority 锁。
5. `ACCEPTED/BUSY/STALE/INVALID/DISABLED` 只描述日志通道，不改变规则 IPC 返回。

**完成条件**：

- L03、L04、L06、L14 的中转部分通过。
- Authority 主线程、登记锁和规则 worker 没有日志文件 I/O 或阻塞日志 IPC。
- 管理服务不可用时，目标仍能登记、接收快照和执行编辑命令。

**回滚点**：通过协议版本开关禁用远程日志，保留 Authority 本地固定错误码后备输出。

### P4：目标进程日志客户端

**写入范围**：`inject/TargetDiagnosticClient.java`、`TargetDiagnosticBuffer.java`、`TargetEntry.java` 接线、目标端 JVM 测试。

**实施内容**：

1. 每个目标进程启动生成 `sourceId`、`bootScope` 和实例内 `seq`；永久身份由 Authority 在握手时覆盖。
2. 目标主线程、Hook 和窗口运行时只做非阻塞 `tryEmit`，批量发送线程独立于连接线程和主线程。
3. Binder 未就绪时保存有限基础事件；超出容量丢弃低级别，累计 dropped/expired/busy/rejected。
4. 重连时不得为旧批次重新贴当前 generation；代次不匹配直接丢弃并重新握手。
5. 目标进程不写文件、不创建前台服务、不读取管理端日志。

**完成条件**：

- 同包多进程、目标重启、Authority 重启和管理端回收均不串号。
- 目标日志洪峰不会影响宿主主线程或规则效果。
- 断联期间不因日志而触发规则服务重连风暴。

**回滚点**：关闭 `TargetDiagnosticClient`，目标仍通过门面输出受限 logcat 后备日志。

### P5：核心业务埋点

**写入范围**：按链路分批，每批只改一个业务域。

| 子批 | 主要文件 | 事件 |
| --- | --- | --- |
| P5.1 | `ModuleEntry`、`SystemEntry`、`TargetEntry`、`Authority` | 初始化、登记、断联、重连、能力降级 |
| P5.2 | `Authority`、`StoreConnection`、`RuleStorageService` | 加载、提交、回放、未确认、发布、刷新 |
| P5.3 | `TargetEntry`、`WindowRuntime`、`WindowSession`、`WindowBinding` | 窗口挂载、卸载、快照应用、恢复 |
| P5.4 | `ReferenceMatcher`、`RuleIndex`、匹配调用点 | 状态、原因码、候选数、耗时、聚合 |
| P5.5 | `WindowEffects`、编辑器和预览链路 | 实际应用、跳过、失去所有权、恢复、预览失败 |

每个子批先写事件目录和测试，再改埋点。不得为了打印诊断信息重新遍历 View 树或读取敏感文本。匹配器应返回状态和原因码，日志层只记录返回结果。

### P6：管理端查看、策略和导出

**写入范围**：`manager/diagnostics/**`、设置页导航、策略持久化和 SAF 导出测试。

**实施内容**：

- 默认基础模式 INFO 及以上；支持关闭、WARN+、基础和限时详细。
- 详细模式只针对一个应用开放 15 分钟，重启、清空和到期自动降级。
- 本地查询使用后台线程和游标，按域、应用别名、级别、事件、时间、请求和版本筛选。
- UI 明确显示未开启、无事件、断联、缺口、已过期和存储失败，不把空结果显示成“没有问题”。
- 导出使用系统文档选择器，后台流式生成 `manifest.json`、三域 JSONL 和 `health.json`，不直接打包日志目录。
- 清空先创建新代次并持久化清理标记，文件删除完成后才报告成功。

**完成条件**：

- 管理 UI 未打开时日志仍可接收和落盘。
- 离线查询、导出中轮转、清空中进程死亡和策略到期均有测试。
- 导出文件不包含真实 UID/PID、密钥、规则原文或标记敏感文本。

### P7：门禁、性能和真机验收

**写入范围**：`scripts/verify-diagnostics.ps1`、`docs/verification.md`、测试宿主及 CI workflow。

**门禁**：

- 直接平台日志调用白名单。
- Writer 安装点白名单。
- 日志目录写入点白名单。
- AIDL 只允许日志服务使用诊断接口。
- 禁止无界队列、逐条 Binder、主线程文件 I/O 和日志依赖规则 worker。
- 禁止敏感字段名和任意异常文本入事件。

**验证顺序**：

1. JVM：事件合同、编码解码、预算、限流、聚合、轮转、损坏恢复和清空代次。
2. Android 构建：三进程类加载、AIDL 生成、Manifest 权限和 R8 配置。
3. 无注入模拟器：管理端本地 Writer、UI、离线查询、导出、清空和崩溃应急。
4. 注入真机：Authority、目标进程、管理服务和多个目标实例的全链路。
5. 故障注入：管理端回收、Binder 死亡、慢接收、磁盘满、写入异常、版本混用和旧回包。
6. 性能：关闭/基础/详细三档各三轮，记录帧耗时、提交延迟、IPC、内存、唤醒和日志丢弃。

基础模式的验收目标保持设计文档约定：帧耗时和提交延迟 P95 相对关闭日志增加不超过 5%；超出时先降低采样和聚合频率，再复测，不通过不得扩大详细埋点。

## 5. 依赖关系与建议提交序列

```text
P0 事件模型与门面
 └─> P1 管理端 Writer
      └─> P2 管理端接收服务
P0 ──> P3 Authority 中转 ──> P4 目标客户端
P0 + P1 + P4 ──> P5 业务埋点
P1 + P5 ──> P6 UI / 策略 / 导出
P0..P6 ──> P7 门禁 / 真机验收
```

建议每个阶段至少一个可回滚提交，提交信息按能力命名：

1. `feat(diagnostics): add structured event contract and sink`
2. `feat(diagnostics): add bounded segmented local writer`
3. `feat(diagnostics): add manager log ingest service`
4. `feat(diagnostics): add authority diagnostic relay`
5. `feat(diagnostics): add target process client`
6. `feat(diagnostics): instrument lifecycle and storage events`
7. `feat(diagnostics): instrument matching and effect events`
8. `feat(manager): add diagnostic viewer and export`
9. `test(diagnostics): add static gates and device acceptance evidence`

不得在一个提交中同时修改 AIDL、Authority 核心状态机、目标窗口执行逻辑和管理 UI。每次 AIDL 变更都要先完成协议测试，再接入调用方。

## 6. 风险控制与暂停条件

遇到以下任一情况，应暂停扩大埋点，先修复基础设施：

- 日志 IPC 或文件 I/O 出现在目标主线程、Authority 业务锁或规则 worker。
- 日志队列可以无界增长，或目标日志能驱逐 system/manager 分区。
- 日志服务不可用时规则保存、快照分发或效果恢复行为改变。
- 清空后旧代次日志重新出现。
- 日志文件包含窗口文本、View 文本、规则原文、令牌或完整异常消息。
- 无法区分“未采集”“未发布”“未应用”“未匹配”和“执行后恢复”。
- 基础模式性能回归超过 5% 且没有明确的采样调整方案。

## 7. 可靠性收敛进度

| 阶段 | 当前实现和证据边界 |
| --- | --- |
| R0 | `409c07a1`：验证脚本、开发分支触发和采样工具。CI 配置不是托管运行结果。 |
| R1 | `d35e8a11`、`88054015`：事件合同、整批接收和分域预处理。按条数和编码成本分摊预算，不将其解释为实测堆上限。 |
| R2 | `ccfbe6dc`、`88054015`：Writer 暂停与恢复、崩溃身份和跨组件续清。Writer 致命失败仍需重启恢复。 |
| R3 | `c14fcd6d`：可选能力协商、分类交付、策略回执、解绑前异步排空。日志登记失效时舍弃缓存，不跨实例重放。 |
| R4、R5 | 生产策略和编码路径收敛，重复 Hook 失败聚合；`332d3f0e` 起提供诊断解释、单页显示和分段导出信息。 |
| R6 | `71d3f04b`：管理端独立临时目录 AndroidTest 接入普通模拟器 smoke。真机联调与性能仍待执行。 |

## 8. 实施完成定义

日志系统只有同时满足以下条件，才可从“提案”改为“已实现”：

- P0 至 P6 的代码和测试完成。
- P7 的静态门禁、JVM、构建、模拟器和注入真机证据均已记录。
- 三个进程的日志来源、实例隔离、代次、序号缺口和丢弃统计可查询。
- 规则加载、保存、撤销、分发、匹配、执行和恢复的关键链路可关联。
- 管理端可离线查看、清空和导出脱敏诊断包。
- 日志服务故障不会改变规则与宿主行为。
- `docs/verification.md` 明确写出构建版本、设备环境、测试提交和未验证项。
