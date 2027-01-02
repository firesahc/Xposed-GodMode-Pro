# 统一规则模型、两级匹配与分类型操作

**设计决策已采纳，适用于 Schema 8 和通信协议 V12。** 规则模型的历史实现见 `30d80e0a`、`2e1d2a06` 和 `8b53c202`。本文解释方案 C 和 A09-2 的取舍及其在代码中的落点。跨进程职责与依赖边界见[项目级架构合同](architecture.md)。行为合同见[两级独立匹配设计](two-level-matching.md)，执行时序见[两阶段执行设计](two-phase-execution.md)，测试与设备证据见[验证记录](verification.md)。

## 1. 一条规则回答哪些问题

以“在会员页移除带有广告标签的整张卡片”为例。先用窗口条件确认会员页，再在指定列表的每张同类卡片内查找广告容器。找到唯一容器后，才把操作对象映射到它所在的卡片。用户也可以保留相同条件，只移除容器。

| 决定 | 在示例中的取值 | 代码中的归属 |
| --- | --- | --- |
| 哪些窗口适用 | 指定 Activity 内存在带「会员中心」标题的面板 | `WindowSelector`，可选择 0–2 组 `features` |
| 在哪里查找 | 某个 RecyclerView 的同类卡片内 | `ItemScope`，为空时在整个窗口内查找 |
| 查找什么 | 内部存在「广告」标签的容器 | `ElementConditions` |
| 对谁操作 | 该容器所属的卡片 | `Target.ITEM_ROOT`，也可选 `ELEMENT` |
| 执行什么 | 移除并收起空间 | `ElementOperation` 中的 `Remove` |

窗口规则只需第一级匹配，当前动作固定为关闭。元素规则需要两级匹配，动作可选移除或修改。两类规则分别保存完整的窗口条件。编辑器在当前窗口页配置一次，进入元素页后沿用，保存时将条件写入各自的规则。删除关闭规则或更换当前窗口特征，不会改写已保存的元素规则。

## 2. 方案 C 统一了什么

```mermaid
flowchart TD
    R[Rule] --> W[WindowRule]
    R --> E[ElementRule]
    W --> L1[WindowSelector]
    W --> D[固定动作：关闭窗口]
    E --> S[ElementTargetSelector]
    E --> O[ElementOperation：移除或修改]
    S --> L1
    S --> I[可选 ItemScope]
    S --> T[Target：元素或卡片]
    L1 --> A[窗口类型、宿主、拥有者]
    L1 -->|features| C1[最多两组窗口特征 ElementConditions]
    S -->|conditions| C2[操作元素的 ElementConditions]
    C1 -.使用相同结构.-> C[ElementConditions]
    C2 -.使用相同结构.-> C
    C --> SELF[自身属性 self]
    C --> CHILD[可选内部特征 descendant]
    SELF --> P[ElementSelector]
    CHILD --> P
```

图中实线表示类型组成，虚线表示复用相同的条件结构。每组窗口特征和元素条件独立取值。`ElementSelector` 只描述一个节点的类型、资源 ID、文字、内容描述、直接父容器类型和结构路径。`descendant` 也使用这个叶子类型，因此只能配置一层内部特征。该特征可位于任意允许的后代深度，无须是直接子节点。

### 为什么窗口特征使用 ElementConditions

窗口需要回答“是否存在符合条件的元素”。如果让 `WindowSelector.features` 持有 `ElementTargetSelector`，它会再次包含 `WindowSelector`，还会引入卡片范围、对象映射和递归校验。直接使用完整的元素条件，足以描述一个带内部标签的窗口特征。

### 两组独立特征和一组内部特征

Schema 8 用用户选择的控件表达全部窗口内容，不再设标题或正文专用字段。控件名称与显示文字只作为匹配值，不能用于推断业务状态。限定两组可以同时表达原来的标题及正文，还可以选择任意两处内容，无需扩展出递归条件树。

- **两组独立特征**。例如选择一个版本标签和另一个更新按钮。两组同时成立，且可以落在两个不同的自身节点上。单组有多个候选也可以成立。
- **一组带内部特征**。例如选择一个面板，再指定其内部必须有版本标签。后代只收窄这个面板的匹配范围，面板仍算一组。另一组仍可单独设置自己的内部特征。
- **顺序与实例**。编辑会话保留槽位及实际实例，替换其中一组时核对另一组。持久化时 `WindowSelector` 按完整结构排序。交换 A、B 既不改变行为，也不生成新的窗口分组。重复条件不能占用两组。

完整定位对象仍有独立用途。选择操作前，编辑器已经要定位元素。选图返回时，需要比较原窗口、列表、元素条件和操作对象。运行时也需要用这四项判定两条规则能否复用定位结果。保留 `ElementTargetSelector(window, item, conditions, target)`，可让这些调用方用同一个值完成核对。

### 为什么选方案 C

讨论中的方案 B 与 C 都保留完整定位对象，并允许窗口特征配置内部条件。方案 B 将改动集中在新增能力。方案 C 还把影响正确性的几处判断放到共同入口。

| 共同入口 | 解决的具体问题 |
| --- | --- |
| `ReferenceMatcher.matchCandidate` | 两级都检查同一候选的自身属性和内部条件，避免从兄弟容器借用标签 |
| `Rule.hasDescendantConditions` | 即使只有窗口条件带内部特征，运行时和预览也能识别列表边界观察需求 |
| `TargetEditor.EvidenceRole` | 窗口特征和操作元素都能选择内部特征，确认或取消后回到正确的父页面 |
| `RuleCodec` 的条件读写方法 | 两级使用相同的自身选择器、后代存在标志和可选后代选择器布局 |

这些入口沿用现有快照、索引和编辑会话。窗口关闭将来出现第二种独立操作时，再评估专门的窗口操作类型。当前无需公共动作层、递归条件树或独立窗口分组表。

## 3. 同一条件怎样得到不同结果

```mermaid
flowchart TD
    S[本轮只读 WindowSnapshot] --> W[按应用、窗口身份及已选属性检查]
    W --> L1[逐组检查存在性，双组要求不同自身节点]
    L1 -->|窗口规则| CLOSE[核对关闭资格与窗口实例]
    CLOSE --> DISMISS[同规则复验后尝试关闭]
    L1 -->|元素规则| RANGE{查询范围}
    RANGE -->|唯一匹配| ALL[当前窗口为一组]
    RANGE -->|信息流| CARDS[定位列表，每张同类卡片为一组]
    ALL --> MATCH[逐个候选检查自身与内部特征]
    CARDS --> MATCH
    MATCH --> UNIQUE{组内能否证明唯一}
    UNIQUE -->|否| SKIP[该组不产生新目标]
    UNIQUE -->|是| ANCHOR[基准元素]
    ANCHOR -->|ELEMENT| APPLY[操作裁决与执行]
    ANCHOR -->|ITEM_ROOT| ROOT[映射到所属卡片]
    ROOT --> APPLY
```

图中省略了未通过窗口检查的分支。未命中、观察不完整和会话不可用分别保留自己的状态。匹配器只返回判断和目标，实际关闭、属性写入与恢复由运行时负责。两级匹配描述查询范围，提前检查与正式检查描述执行时机，这两组概念相互独立。

| 使用位置 | 自身路径起点 | 内部路径起点 | 数量要求 |
| --- | --- | --- | --- |
| 窗口识别特征 | 窗口根 | 当前窗口特征候选 | 每组存在符合条件的候选，两组能分别选到不同节点 |
| 唯一匹配 | 窗口根 | 当前操作元素候选 | 窗口内恰好一个候选符合 |
| 信息流对应元素或整个卡片 | 卡片根 | 卡片内当前基准元素候选 | 每张同类卡片内恰好一个候选符合 |

内部特征只检查严格后代，不能使用自身、兄弟或跨独立列表的节点。路径使用原始子索引。同一容器内出现两次「广告」仍只算一个容器。如果一张卡片内有两个符合条件的容器，该卡片有歧义。即使二者最终都会映射到同一张卡片，也不能合并后执行。

在完整窗口观察中，一个确定的候选即可证明存在。唯一性还要求排除其他可能的候选。必要属性不可读时，不得把未知计为未命中。完整性与恢复细节见[不完整观察与失败](two-level-matching.md#51-不完整观察与失败)。

**关闭权限独立检查。** Activity 只参与定位。Dialog 和 PopupWindow 的关闭规则必须有两组特征，每组自身至少有宿主资源 ID、精确文字或精确描述之一，且至少一组自身含精确文字或精确描述。仅有一个可用控件、只有图形 ID 或只有内部特征的弹窗，均不能通过自动关闭资格。关闭前须再次命中首次候选中的同一条规则，并复核绑定版本、索引、真实拥有者和本次挂载的尝试状态。两个窗口共享相同控件时仍可能同时匹配，用户应选择有差别的内容。

## 4. A09-2 如何保证切换对象时条件不变

以前选择整个卡片时，编辑器会自动补充基准元素的精确文字或描述。用户只改了操作对象，命中的卡片也可能变化。现在由用户决定是否用文字区分广告，编辑器负责展示命中范围、全部同类卡片命中提醒和预览结果。

| 操作 | 条件变化 | 后续处理 |
| --- | --- | --- |
| 首次选择元素 | 按当前可用属性初始化，必要时尝试精确文字 | 用户可修改或明确忽略 |
| 唯一匹配进入信息流 | 保留显式设置及忽略，默认开启卡片内路径，移除窗口自动文字 | 直接进入整卡与先进入对应元素使用相同初始条件 |
| 对应元素与整个卡片互切 | 已确认定位只替换 `target`，未完成草稿保留输入 | 用新快照复验原条件、列表和基准实例，重选操作并预览 |
| 信息流返回唯一匹配 | 清除卡片相对路径，重新判断窗口自动文字 | 保留已确认的内部特征，重新确认操作 |

对于同一快照、同一窗口、同一列表和相同元素条件，`ELEMENT` 的 `targets()` 应与 `ITEM_ROOT` 的 `mappedAnchors()` 一致。两者的最终 `targets()` 可以不同。页面已经换绑或结构已经改变时，应拒绝失效定位，不能从新节点重新采集条件来维持命中。

**示例。** 三张同类卡片的同一位置依次显示「广告」「推荐」「广告」。仅按类型、资源 ID 和位置匹配时，两种操作对象都命中三张。用户增加精确文字「广告」后，两种操作对象都只命中第一、第三张。要按内部标签移除容器，可将容器选为基准元素，再把「广告」设为其内部特征。

## 5. 编辑会话与结果复用

`EditSession` 持有已确认条件、操作草稿和本次窗口内的实例。`TargetEditor` 维护导航、高亮、候选序列和暂未确认的特征选择。管理端持有尚未应用的表单输入。三者的交互与失效规则见[编辑协议合同](editor-protocol.md)。选择内部特征时，命令携带序列版本和位置。切换角色会更换序列，迟到的命令不能确认另一个页面上的候选。

V12 的普通条件、操作、选图和范围命令同时携带选区 ID 与发起时的作用模式。切换范围还要指定新模式。例如从对应元素切到整个卡片后，即使基准选区 ID 保持不变，旧模式下的操作也必须拒绝。协议校验保护编辑意图，A09-2 的条件保留和对象映射继续由同一规则模型决定。V12 不解析旧协议命令。新规则只读写 Schema 8。

| 选择角色 | 选择范围 | 确认或取消后返回 |
| --- | --- | --- |
| `WINDOW_ELEMENT` | 当前窗口 | 窗口页 |
| `WINDOW_DESCENDANT` | 当前窗口特征候选内部 | 原窗口特征条件页 |
| `ELEMENT_DESCENDANT` | 当前操作基准元素内部 | 元素条件页 |

匿名容器可先暂存。确认内部标签只更新父候选草稿，确认父候选时才在同一新快照复验两者及其他已选证据，并替换目标槽位。取消父候选编辑保留原条件。清除唯一有效的内部特征后，禁止仅按类型确认。选图返回、预览和保存都要复验原实例。相同文字的新实例不能接替已经脱离的旧实例。

`RuleIndex` 先在包内按窗口种类与宿主分组，仅在同一轮快照内复用重复查询。

| 复用内容 | 判等键 | 容易混淆的边界 |
| --- | --- | --- |
| 元素规则的窗口判断 | `WindowSelector` | 包含完整的有序规范特征及内部条件。关闭规则单独保留候选身份 |
| 完整元素定位结果 | `ElementTargetSelector` | 包含两级条件、列表范围和 `target`。不同操作内容可共用定位，整卡和对应元素不能共用映射结果 |

定位键只用于查询复用。规则 UUID 标识持久化条目，`Rule.Behavior` 还要区分包名与操作，判重时不含 UUID。导入时如何保留本地身份见[规则管理和归档合同](rule-transfer.md)。规则编码保存身份、稳定条件、目标与操作，不保存窗口会话、候选位置或 View 实例。当前编码限制见[元素操作与编辑会话](two-level-matching.md#元素操作与编辑会话)。

## 6. 从设计定位到代码

| 要核查的行为 | 实现入口 | 回归用例 |
| --- | --- | --- |
| 条件结构、关闭资格和编码 | [Rule](../app/src/main/java/com/firesahc/xposed/godmodepro/rule/Rule.java)、[ActiveRules](../app/src/main/java/com/firesahc/xposed/godmodepro/rule/ActiveRules.java)、[RuleCodec](../app/src/main/java/com/firesahc/xposed/godmodepro/rule/RuleCodec.java) | [RuleTest](../app/src/test/java/com/firesahc/xposed/godmodepro/rule/RuleTest.java)、[RuleCodecTest](../app/src/test/java/com/firesahc/xposed/godmodepro/rule/RuleCodecTest.java) |
| 候选、分组与复用 | [ReferenceMatcher](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/matching/ReferenceMatcher.java)、[RuleIndex](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/execution/RuleIndex.java) | [IndexedMatcherTest](../app/src/test/java/com/firesahc/xposed/godmodepro/runtime/matching/IndexedMatcherTest.java)、[RuleIndexTest](../app/src/test/java/com/firesahc/xposed/godmodepro/runtime/execution/RuleIndexTest.java) |
| 对象切换与实例复验 | [ElementSelectionOptions](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/ElementSelectionOptions.java)、[RuleCapture](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/RuleCapture.java)、[EditSession](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/EditSession.java) | [RuleCaptureTest](../app/src/test/java/com/firesahc/xposed/godmodepro/runtime/window/RuleCaptureTest.java) |
| 嵌套编辑与效果恢复 | [TargetEditor](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/editor/TargetEditor.java)、[WindowBinding](../app/src/main/java/com/firesahc/xposed/godmodepro/runtime/window/WindowBinding.java) | [WindowEditorSmoke](../app/src/androidTest/java/com/firesahc/xposed/godmodepro/runtime/window/WindowEditorSmoke.java)、[ElementEffectsSmoke](../app/src/androidTest/java/com/firesahc/xposed/godmodepro/runtime/window/ElementEffectsSmoke.java) |
