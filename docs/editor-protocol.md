# 编辑会话与跨进程协议合同

[项目级架构](architecture.md)规定进程边界。本文规定编辑意图、会话、目标命令和提交回执如何协作。V12 使用字符串命令和 Bundle 回复。管理端、系统与目标进程须同时加载 V12，发现与存储连接分别使用 `DISCOVER_V12` 和 `STORAGE_V12`。不接受旧协议连接、缺少身份的旧命令或旧回执，不提供降级路径。规则编码为 Schema 8，拒绝旧版本规则。实现与验收进度见[符合性记录](architecture-status.md)。

## 谁能改变什么

| 所有者 | 可改变的事实 | 失效处理 |
| --- | --- | --- |
| 编辑许可与 Android 服务 | 启动许可及代次、前台服务、通知、磁贴、悬浮窗生命周期 | 关闭许可先作废旧启动请求。停用工具栏保留许可 |
| 管理端会话协调 | 当前连接意图、自动或手选模式、串行队列、选图票据、回执消费 | 切换或退出递增会话代次，旧任务不能更新新界面 |
| EditorWindow 与 UI | 输入焦点、滚动、尚未应用的表单 | 重组和恢复只渲染，不重发命令 |
| Authority | 进程登记、授权 token、当前授权的撤销栈 | 重新授权不继承原栈，临时失焦需区分可见性和授权存续 |
| TargetEntry | 调用者、token、目标可见性与焦点复核 | 在 Binder 入口使旧授权失效，在目标主线程清理编辑器 |
| TargetEditor | 窗口页面、序列、位置、角色、高亮、待确认的父子候选 | 取消后回到父页面，切换角色替换序列 |
| EditSession | 已确认条件、实例、操作草稿、预览请求及捕获资源 | 复验失败不得捕获。撤权清理临时资源，不卸载正式规则 |

管理端的 [EditorSettings](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorSettings.java) 持久化编辑许可、代次和工具栏偏好。[EditorEntries](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorEntries.java) 管理快捷通知、磁贴及启动意图。[EditorService](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorService.java) 复核启动请求，持有前台服务、悬浮窗和连接意图，与 [EditorCommands](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/overlay/EditorCommands.java) 协调串行调度。

[ControlClient](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/control/ControlClient.java) 在管理端工作线程使用授权、发送请求并核对回执。[PreviewAttachment](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/control/PreviewAttachment.java) 只在保存确认后压缩和附加截图。公共 IPC 层只传输受控像素，不执行附图、存储或管理端诊断策略。

目标入口与编辑状态分别见 [TargetEntry](../app/src/main/java/com/firesahc/xposed/godmodepro/inject/TargetEntry.java)、[TargetEditor](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/editor/TargetEditor.java) 和 [EditSession](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/EditSession.java)。[EditorPageReply](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/editor/EditorPageReply.java) 从已观察的值组装页面字段，不驱动导航、重扫窗口或重新匹配。

## 从连接到选择

1. 目标端聚合默认显示器上已恢复 Activity 及所属窗口的可见性和焦点。Authority 核对登记实例、调用身份和进程重要性。自动跟随要求唯一聚焦候选，手选要求可见且符合资格。无可靠目标时等待。分屏手选保持到失效或用户主动恢复跟随。
2. 同目标心跳保留已有授权。输入或拖动期间用状态查询保活，避免覆盖尚未应用的输入。目标未提供可靠前台上报时不能自动跟随。目标收到授权后，在首条有效命令到达时才创建编辑器。
3. 每次只向工作线程提交一条命令。仅可覆盖尚未发送的连续 `seek:` 位置，`finish:` 可替代队尾待发位置。保留松手、离散操作及命令间顺序。队列屏障可以跳过旧页面渲染，不能吞掉已获得的提交回执。
4. 目标端沿冻结候选序列拖动浏览，松手后重新观察窗口并核验实例、结构及绑定版本。窗口切换、失效或撤权后丢弃旧候选。每个候选的序号只在该序列内有效。

分派时 `EditorCommands.Flight` 固定命令、目标、手选模式、会话代次、许可代次和起始时间。切换会话立即作废旧命令，仍由原工作项占用串行位置直到返回。旧回复只释放自己的位置并允许新队列前进，不能渲染页面、消费新回执或释放后续工作项。捕获返回后、提交前复核在途身份和许可。已发出的写入按实际回执处理。

### 申请与替换授权

1. 切换授权时，管理端先释放自己的旧 token，向同一个 [IAuthority](../app/src/main/aidl/com/firesahc/xposed/godmodepro/ipc/IAuthority.aidl) 读取 `grantRevision()`，将返回值作为 `expectedRevision` 传给 `follow` 或 `select`。普通申请传空的 `originalTarget`，选图重授传原目标 Binder。复用同目标心跳无需申请新授权。
2. [Authority](../app/src/main/java/com/firesahc/xposed/godmodepro/authority/Authority.java) 在查询进程资格前固定目标登记，返回后在同一把登记锁下检查版本、原登记、可见性与前台条件。准备新 token 的死亡监听后才可替换授权。失败的前置检查不会撤销已有授权。后续通知目标失败时清除新授权。
3. [GrantSlot](../app/src/main/java/com/firesahc/xposed/godmodepro/authority/GrantSlot.java) 随授权建立、替换、撤销和整体失效推进版本。即使期间从空闲变为占用又回到空闲，旧申请也不能继续。旧 token 的释放和死亡回调只对自身有效。授权版本只在当前 Authority 实例内比较。
4. 同一版本下最先通过最终检查的申请生效，不保证最后发起的用户意图获胜。冲突不重放原请求。手选申请失败返回目标选择，自动跟随可在下一次心跳重新观察前台。
5. 管理端在阻塞返回后、申请授权和分派下一条目标命令前复核在途身份，包括首次复位。已经发出的写入按原回执处理，旧任务仍要关闭共享资源并释放自己的 token。

## V12 命令边界

[EditorCommand](../app/src/main/java/com/firesahc/xposed/godmodepro/ipc/EditorCommand.java) 约定目标端命令的字段和解析方式。`selectionId`、选图票据与范围预览票据使用规范 UUID 字符串。候选命令使用 `<version>:<position>`，仅取消候选时允许空序列的位置为 `-1`。遇到未知命令、缺少参数或非法格式时拒绝分派。

| 意图或命令示例 | 在哪里解释 | 必须保留的判断 |
| --- | --- | --- |
| `follow`、`targets`、`select`、`release` | 管理端协调连接并调用 Authority | 只向原会话交付结果。目标列表和释放不要求返回编辑页面 |
| `windowPrev`、`windowNext`、`back`、`seek:`、`finish:` | 目标端导航 | 活动窗口、当前页面、对应候选序列及位置 |
| `beginEvidence:<slot>`、`clearEvidence:<slot>` | 窗口页编辑识别特征 | 槽位为单个数字 `0` 或 `1`。开始选择可指向已有项或末尾新项，清除仅可指向已有项。拒绝跳号和无槽位的旧命令 |
| `whole`、`enterElements` | 进入整窗确认或元素编辑 | 要求当前窗口条件有效。整窗还须复核关闭资格并生成关闭草稿，确认前不关闭 |
| `evidenceCondition:`、`confirmEvidence:`、`beginDescendant:` | 目标端候选选择 | 角色、序列版本、位置及实际实例。父子候选最终在同一快照复验 |
| `condition:<selectionId>:<mode>:<options>` | 已选择元素的条件修改 | 核对选区与当前模式，再解析条件。条件中的冒号属于参数内容 |
| `scope:set:<selectionId>:<mode>:<next>` | 切换作用范围 | 核对原模式、选区及新范围的准入条件，成功后按新对象复验 |
| `op:set:<selectionId>:<mode>:<operation>` | 设置元素操作 | 核对选区、模式、预览状态及实际对象能力。操作参数由 `OperationCommand` 解析 |
| `preview`、`cancelPreview` | 临时效果 | 预览前复验选区和实例，取消只释放临时效果。带图路径须先确认能力 |
| `previewRange:<selectionId>:FEED_ROOT:<ticket>`、`previewRangeWithImage:<selectionId>:FEED_ROOT:<ticket>` | 用户主动预览整卡隐藏范围 | 要求聚焦、原选区、当前收起草稿和本次有效票据。带图命令复用截图能力检查 |
| `op:pick:<selectionId>:<mode>`、`resumePick:<ticket>` | 目标签发票据，管理端启动系统选图并返回 | 发票前核对选区和模式，返回时核对原目标、单次票据与书签 |
| `save`、`undo` | 管理端发起的跨进程用例 | 保存先向目标 `capture` 或 `captureWithImage`，撤销目标由原授权历史固定。二者都由 Authority 提交 |
| `status`、`reset` | 目标端页面查询或复位 | 状态查询可保活，复位会改变编辑状态，不能盲目重放 |

`selectionId` 与 `mode` 取自发起操作时的选区和 `selectionMode`。模式为 `UNIQUE`、`FEED_ELEMENT` 或 `FEED_ROOT`，`next` 表示请求切换到的模式。选区 ID 相同但当前模式已经改变时，拒绝旧命令。身份缺失、模式非法或已过期时不得用接收时的选区补齐，不得更新草稿。识别候选沿用序列版本和位置，取消候选保留原已确认条件。

即使管理端已分类命令，目标仍须复核授权。自动跟随失焦但仍可见时，当前入口只放行状态查询、条件、范围、识别条件、操作配置类命令及取消预览，分派后仍须检查各命令前置条件。不得据此允许新保存、撤销或其他要求聚焦的操作。

## 窗口特征与范围

1. 目标端按用户选择顺序维护最多两组窗口特征。每项是 `ElementConditions` 及其对应控件实例，允许附加一个严格后代条件。候选页用 `evidenceSlot` 固定本次窗口特征的槽位，父子切换不改变所属项。更换或取消一项不得改写另一项。失效的既有条件继续占位，重新选择或显式清除前不得以剩余条件保存。
2. 在窗口页选择两项时，用户必须选择两个不同的自身节点。正式规则按完整字段规范排序，互换顺序不改变匹配、分组和判重。执行时两组均须有满足条件的不同自身节点，每组无需单独唯一。标题与正文按普通元素显式选择，协议不再提供专用标题条件。
3. 元素规则允许零至两组特征。Dialog 或 PopupWindow 零特征时，管理端要求用户确认同类窗口范围。确认只对当前窗口和本次进入操作有效，不写入持久化规则，不授予整窗关闭资格。
4. 整窗关闭要求两项，每项自身须有宿主资源 ID、精确文字或精确描述，且至少一项自身含精确文字或描述。内部特征仅收窄范围。实际关闭还要复核会话、窗口归属和原命中规则，详见[两级匹配合同](two-level-matching.md)。

## 状态、选区与资源

打开输入时固定管理端会话、目标、窗口和页面，再按页面记录原选区与模式或候选角色、槽位及坐标。主题重建时沿用原身份。心跳发现身份变化时关闭失效输入，应用前再次核对。已排队的命令保留原参数。工具栏折叠或队列阻止页面展示时，独立提示已收到的提交回执。

[EditorPage](../app/src/main/java/com/firesahc/xposed/godmodepro/ipc/EditorPage.java) 检查目标页面的游标和身份字段。窗口 ID 为长整数，仅无窗口的窗口页可为零。窗口页和整窗确认页的版本、位置、总数为 `0 / -1 / 0`。元素和候选页使用正版本，空序列位置为 −1，非空序列满足 `0 ≤ position < total`。拖动时可有位置而无选区，未定位草稿仍可编辑。可编辑元素必须携带选区和模式，候选必须携带合法角色。附图存在像素时必须提供完整区域，缺失或非法区域使附图失败。

| 数据组 | 来源与消费规则 |
| --- | --- |
| `page`、`windowId`、`version`、`position`、`total` | 目标端生成。要求页面的命令缺少 `page` 时按协议失败处理。`windows`、`elements`、`whole`、`evidence` 分别表示窗口、元素、整窗确认和候选页 |
| `selectionId`、`selectionMode`、`evidenceRole` | 只解释当前页面提供的字段。基准元素未变时选区 ID 可不变，切换作用对象仍须清除旧操作并复核能力 |
| `evidenceCount`、`evidenceSlot` | 已确认项数含失效项，取值 0–2。编辑槽位为 0 或 1，界面序号从 1 开始 |
| `evidence`、`evidence2` | 分别对应两项。按前缀附加 `Invalid`、`Class`、`Resource`、`Text`、`Description`、`Parent`、`Path` 等事实。内部条件在相应前缀后再加 `Descendant` |
| `canClose`、`canDismiss` | 前者描述窗口实际关闭能力。后者还要求窗口就绪、两项均有效并满足关闭资格。不能从提示推断能力 |
| `windowReady`、`located`、`canSave` | 目标端提供当前观察结果。未提供窗口就绪字段时提示重载，明确未就绪时提示等待。保存前再次复验 |
| `recovering`、`recoveryTicket`、`rangePreviewing` | 等待原选区复验及等待用户选择期间 `recovering` 为真，只有提供有效票据才可发起范围预览。范围预览成功后 `rangePreviewing` 为真，工具栏持续提示实际方式 |
| `opAccepted`、`canUndo` | 操作接受只更新草稿。管理端从授权回执维护撤销提示，最终资格仍由 Authority 决定 |
| `commitStatus` | 可选，管理端将本次提交的结果投影到页面。缺失表示该页没有附带提交判断。目标页面无权确认写入 |
| `notice`、`observationIncomplete` | 目标端按 [EditorNotice](../app/src/main/java/com/firesahc/xposed/godmodepro/ipc/EditorNotice.java) 的枚举名给出命令原因。观察不完整独立表达，可与原命令提示并存 |
| `message`、`messageKind` | 仅供管理端本地展示。管理端校验页面后按原因、数量和观察状态生成文案及 `INFO`、`WARNING` 或 `PREVIEW` 类别，不采信目标端传来的展示文字 |

[EditorMessages](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/control/EditorMessages.java) 将缺省反馈解析为 `NONE`，未知原因显示中性提示。提示不改变操作资格、预览状态或恢复票据。身份、游标或能力组合非法仍拒绝页面。目标端没有权威回执写入权，管理端在解析前剥离外来 `commitStatus` 与 `receiptNotice`。

`capture` 与 `captureWithImage` 使用独立的 `EditorPage.requireCapture` 校验，回复必须有 `rule` 键。成功时为非空编码，不能同时声明 `recovering` 或 `needsOperation`。失败时为空值，按恢复状态或缺少操作等原因处理，不向 Authority 提交。带图路径同样要关闭共享资源。

目标读取宿主原值时可能同步触发换绑或脱离。交付可编辑页面前复核窗口、选区、选项和失效状态。丢弃失效页面，不确认旧操作。无关行换绑沿用 EditSession 的关联判断，不按窗口版本统一清空表单。

`selected` 是基准元素，`target` 是实际操作对象。整卡预览和保存同时核验卡片实例及 `mappedAnchors()` 对应实例。目标变化后不能沿用旧对象的操作能力。所有修改和信息流操作必须成功预览后才可保存。预览和正式应用共享[效果裁决](two-phase-execution.md)。

## 整卡收起与范围预览

1. `FEED_ROOT` 的 `Remove(false)` 先尝试真实收起。只有已经生效、随后完整观察发现目标严格增加，且原窗口、列表、绑定、基准与卡片实例、原证据仍有效，歧义没有增加时，才可尝试一次恢复。缺项、换绑、观察不完整和效果写入失败均无此资格。
2. 撤回临时效果，释放本次截图。下一次正常完整观察按原选区复验，原集合仍有差异就失效。不得重选、自动扩张或反复等待。恢复期间禁止保存。`status` 和捕获共用目标端判断，抢先捕获不得提交写入或消耗恢复资格。
3. 原选区完整恢复后，目标端提供绑定当前草稿的单次票据。只凭选区 ID 无法识别同一选区的新操作。变更草稿、取消、离开选区或撤权使旧票据失效。管理端不得自动发起范围预览。
4. 用户选择后，带图路径重新尝试捕获预览前截图。沿用原规则 ID 和匹配条件，仅将本次临时效果改为 `Remove(true)`。必须实际保位隐藏且通过全部预览复验，正式收起覆盖或写入失败不得算成功，也不再递归恢复。
5. 保存前复验当前范围预览和原草稿。提交原始 `Remove(false)` 编码。范围预览只确认隐藏范围，正式布局由两阶段执行裁决。票据和预览方式均不写入规则库。

## 外部选图

1. 仅向管理端内部 Activity 交付临时读取权限。选图期间暂停自动跟随，继续检查锁屏、编辑许可和悬浮窗权限。目标仍按原条件撤权并释放编辑器。
2. 一次性票据关联最长三分钟的定位信息，包括控件弱引用、窗口和绑定版本、条件与已确认操作。书签不保留授权或临时预览。
3. 返回时核对会话与票据，最多等待三秒让原目标恢复资格。只有目标在分派 `status` 前明确返回授权失效错误 `expiredGrant=true` 才允许重授。普通错误、超时与非法页面不可据此重授。系统和管理端都要核对同一目标 Binder。
4. 重新观察并复验窗口、目标、证据集合与作用范围后才自动回填表单，仍需用户应用修改。原实例失效时仅允许用户在同一进程内重新选择并主动载入输入。断联、切换进程或退出后不沿用旧输入。迟到或重复回包不能自动应用。

票据只在匹配时消费，错票不能清除另一份有效书签。管理端对同一请求只接受一次恢复答复。

| 目标回复 | 管理端行为 |
| --- | --- |
| `restoredPick` 为原票据 | 同一表单、选区与模式仍有效且可编辑图片时回填。取消选图不覆盖原图 |
| `reselectTicket` 为原票据 | 窗口页仅保存手动恢复的输入副本，不写入当前表单 |
| 两者都无、并存或票据错配 | 丢弃本次图片。普通状态页不表示恢复成功 |

## 提交与回执

Authority 的 `change` 回调使用 [CommitReceipt](../app/src/main/java/com/firesahc/xposed/godmodepro/ipc/CommitReceipt.java)。Bundle 必须且只能包含四个字段，`commitRequest` 为本次请求 UUID 字符串，`commitStatus` 与 `commitReason` 为下表配对的字符串，`canUndo` 为布尔值。管理端核对请求、字段数量、类型与组合。缺失、额外字段、错配或非法枚举都不能确认写入。发送后未取得有效回执按未确认处理，不自动重新提交。

| `commitStatus` | `commitReason` | 管理端处理 |
| --- | --- | --- |
| `CONFIRMED` | `APPLIED` | 记录成功，随后才允许附图和复位。撤权后仍可能收到确认，此时不能继承原授权的撤销能力 |
| `REJECTED` | `CONFLICT`、`NO_UNDO`、`UNAVAILABLE` | 明确拒绝，不附图。按回执更新撤销提示，`NO_UNDO` 仅适用于撤销并要求 `canUndo=false` |
| `UNKNOWN` | `UNCONFIRMED` | 结果未知，要求 `canUndo=false`。提示用户核对规则列表，不假定存储已回滚 |

```mermaid
sequenceDiagram
    participant M as 管理端
    participant T as 目标进程
    participant A as Authority
    participant S as 管理端存储
    opt 保存
        M->>T: 复验并捕获草稿
        T-->>M: 规则与可选共享像素
    end
    M->>A: 授权、请求 UUID、规则或撤销意图
    A->>A: 固定操作及撤销目标
    A->>S: 绑定完成并复核后提交
    alt 同代次有效确认
        S-->>A: 操作回执与启用快照
        A->>T: 向原应用单向发布
        A-->>M: 提交确认与撤销提示
        M->>M: 先记录回执
        opt 保存且有可用截图
            M->>S: 独立附图
        end
        M->>T: 复位页面
    else 明确拒绝或最终无法确认
        A-->>M: 若连接有效则返回 REJECTED 或 UNKNOWN
        M->>M: 记录反馈，不自动重发保存或撤销
    end
```

- **准入。** 匹配命中不授予编辑权限。Authority 校验调用方、有效授权、当前目标与包名。绑定存储后每次发送前复核进程资格、授权、目标注册身份、前台条件及代次。锁内复核通过即受理，存储调用在锁外执行。存储远程入口只接受系统 UID。
- **确认。** 保存或撤销经存储确认后才分发。同代次有效回执按原应用发布，只有仍持有原授权的会话接收撤销记录。短暂失焦不丢弃已受理操作的记录。授权更换不转移历史，代次变化不发布旧结果。撤权不会回滚已提交写入。
- **重试。** 存储调用发生远端异常时最多重试一次，复用原请求、操作及撤销目标，不能再次弹栈。未发送或明确在写入前拒绝且无其他未确认发送时，保留此前可用的撤销栈。
- **未知。** 若仍有已发送尝试无法确认，Authority 清空原授权撤销栈、封存该请求并保留已确认请求记录。同代次且原应用仍有目标时安排只读刷新。读取或编译失败保留上次有效快照。管理端等待超时只能说明未取得回执，不能据此推断存储结果或重新保存。
- **反馈。** 管理端以 [CommitFeedback](../app/src/main/java/com/firesahc/xposed/godmodepro/manager/control/CommitFeedback.java) 保留保存或撤销身份与权威原因，先记录回执，再附图和复位。工具栏仅在反馈区能呈现此回执时消费，否则由当前会话通过 Toast 交付一次。折叠、输入、快速浏览、恢复、隐藏反馈的详情页或队列屏障不能吞掉回执。回执改走 Toast 时，保留原有窗口提示，以免展开工具栏时重复展示提交结果。仅当自动跟随目标在分派前明确以 `resetAwaitingFocus` 拒绝复位，才可在原会话内重试复位，重试窗口一秒。页面不可用时可单独提示回执，旧回复不能进入新会话。普通错误、失联及已分派命令不得触发此重试。
- **管理变更。** 管理端改动命中当前授权栈内任一规则时清空该栈，保留已确认请求记录。管理端本地提交与目标同步分开报告，见[管理变更刷新](rule-transfer.md#管理变更的刷新与恢复)。

## 超时、停止与验收

当前工具栏按一秒心跳检查，待处理请求超过六秒触发安全停止检查。单次回调等待五秒，单次存储绑定等待三秒，选图返回资格轮询窗口三秒，外部选图上限三分钟。各计时起点不同，不能相加当成端到端保证。阻塞式 Binder 调用也不能据此假定可中断。

停止时先阻止新命令并失效原会话，清除票据与回调，中断等待并在原串行工作线程释放连接。迟到的共享像素必须关闭。目标撤权或过期时释放选区、临时效果与高亮。下一会话不能恢复已失效授权的撤销栈。

回归须覆盖零特征范围确认、第二槽位添加与更换、任一项失效、同一控件重复选择、取消保留原条件、两项顺序互换、无图与带图捕获拒绝、未知提示及回执单次交付。还需覆盖旧协议拒绝、身份缺失、同选区换模式、旧候选、拖动后的离散操作、父子候选取消、选图期间换绑、输入法失焦、捕获期间切换目标、超时与销毁后的迟到回复。分别注入三种提交状态、请求错配、非法字段、回执丢失、附图失败与复位失败，核对数据库、撤销历史、页面反馈和目标实际效果。各版本证据见[验证记录](verification.md)。
