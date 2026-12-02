# B7HQ 竞赛战术助手（Java 离线版）

> 业余无线电俱乐部竞赛战术助手：值机员问“现在该去哪个波段？”，
> 本机仿真模型通过 **传播计算工具** 与 **日志查询工具** 给出有数据依据的建议，
> 并在满足「换波段后至少停留 10 分钟」「单人连续值机 60 分钟强制休息 20 分钟」
> 等规则的前提下，用动态规划排出未来 4 小时使**预期总分（通联数 × 倍数）最高**的换波段时刻表。
>
> 全栈纯 JDK（Java 17 语法、零第三方依赖、无需互联网）；日志与太阳数据均为程序确定性编造的仿真数据。

---

## 1. 题目要求与实现对照

| 题面要点 | 实现位置 | 可运行证据 |
|---|---|---|
| Java 实现 | `src/main/java/rc/tac/**`（约 20 个类，纯 JDK） | `./build.sh` 用 `javac --release 17` 编译通过 |
| 模型调用传播计算工具回答波段问题 | `rc.tac.agent.Agent` + `RadioTools.OverviewTool/PathTool`；模型服务 `SimModelServer`（OpenAI 兼容 `chat/completions` + `tools/tool_calls` 协议） | `./run.sh ask "现在我该去哪个波段？"` 打印完整工具调用链与中文答案；`output/current_advice.md` |
| 太阳通量 SFI → 最高可用频率 MUF | `rc.tac.prop.PropagationEngine`（`foF2 = 3.2 + 0.030·SFI + 3.2·日照因子`，再乘大圆斜投射因子与多跳衰减） | `./run.sh prop` 矩阵；工具返回 `sfi/foF2Mhz/mufMhz/lufMhz` |
| 路径大圆距离 | `rc.tac.prop.Geo`（Haversine + 大圆中点，地球半径 6371km） | 自检 `Tests.testGeo`（北京-上海≈1068km 等） |
| 两端是否在晨昏线附近 | `rc.tac.prop.SolarGeometry`（NOAA 精简太阳位置：赤纬/均时差/时角→太阳高度角、晨昏邻近度、灰线判定） | 工具返回 `elevHome/elevRemote/elevMid、light*、terminatorFactor、nearTerminator、crossesTerminator` |
| 波段能否通某地区的综合判定 | MUF 因子 × LUF(D层吸收) 因子 × 波段-光照亲和表 × **路径长度适配因子** × 地磁因子 → `rho∈[0,1]` 与中文 verdict | `PathAssessment.reason`；`output/plan.csv` 每槽 `best_rho` |
| 日志查询工具 | `LogQueryTool` 四个视图：`multipliers / band_rates / recent / qso`，读 `data/qso_log.csv`（149 条合成通联） | Agent 调用 `log_query`；`output/plan.json` 含初始掩码 |
| 得分 = 通联数 × 倍数；新倍数更值钱 | 仿真规则：每条 QSO 1 分，总分 = Q 总数 × 已取得模拟分区数（M）；日志已含 3 个分区（M=3），5 个未取得分区是机会 | DP 目标 `Q·popcount(mask)`；答案中的“倍数账”量化解释 |
| 换波段后至少停留 10 分钟 | 5 分钟槽；`Rules` 状态机强制同一波段至少连续 2 槽；并处理与休息规则的边界冲突 | `PlanValidator` 逐段校验；123 项自检 |
| 单人类别强制休息 | 连续值机 ≤12 槽（60 分钟），之后连续休息 ≥4 槽（20 分钟）；DP 可主动安排休息块对齐传播窗口 | 计划中 3 个休息块共 60 分钟；校验通过 |
| 未来几小时换波段计划使预期总分最高 | `Planner.optimize`：48 槽前向 DP，状态 `(波段, 驻留槽数, 连续值机槽数, 休息槽数, 8bit 倍数掩码)`，末端最大化 `Q·M` 并回溯 | `output/plan.md / plan.json / plan.csv`；MC 对比验证 |
| 机房无互联网、模型由本机仿真服务充当 | `SimModelServer` 基于 JDK 自带 `com.sun.net.httpserver`，监听 127.0.0.1；`MockModelBrain` 是确定性工具编排大脑；数据全部本地 CSV | `./run.sh serve-model --port 8787` + curl；`ask/demo` 自动内嵌临时端口服务 |
| 日志和太阳数据你编 | `DataGenerator` 用固定种子/确定性公式生成 `data/regions.csv、solar.csv、qso_log.csv`，可 `gen-data` 复现 | 三个 CSV 已在仓库；重新生成结果一致 |

---

## 2. 快速开始

需要 **JDK 17 或更高**（只需 JDK，不需要 Maven/Gradle，不需要联网，不需要任何依赖 jar）。
macOS 上若 JDK 由 Homebrew 安装但未链接，脚本会自动探测
`/opt/homebrew/opt/openjdk@21|@17|openjdk`，也可用 `JAVA_HOME` 显式指定。

```bash
# 1) 编译并运行全部自检（123 项断言：天文/传播/状态机/DP/MC/Agent HTTP 回路）
./test.sh

# 2) 一键完整演示：模型问答（含工具调用过程）+ 4 小时最优计划 + 蒙特卡洛对比 + 报告
./run.sh demo

# 3) 只问一个问题（默认问题就是“现在该去哪个波段”）
./run.sh ask "现在我该去哪个波段？"

# 4) 只生成计划与报告（可改时域/MC 次数）
./run.sh plan --hours 4 --mc 12000

# 5) 查看传播矩阵诊断（每 30 分钟 × 6 波段的最佳方向/MUF/rho）
./run.sh prop

# 6) 单独启动仿真模型 HTTP 服务（OpenAI 兼容），用 curl 验证
./run.sh serve-model --port 8787
curl -s http://127.0.0.1:8787/healthz

# 7) 重新生成全部合成数据
./run.sh gen-data
```

所有命令均在项目根目录执行；`run.sh` 每次先增量编译到 `out/`。

### 演示结果（默认锚点 2026-12-05T09:00:00Z = 北京 17:00 傍晚）

Agent 完整工具链：`propagation_overview` → 并行 `log_query(multipliers)` +
`log_query(band_rates)` → 并行 `propagation_path(40m,NAW)` + `propagation_path(20m,SA)`
→ `build_schedule` → 中文结论。最终建议与 DP 第一动作一致：

- **09:00–09:10 切到 20m（14.1 MHz）主攻南美圣保罗 SA（模拟分区 z11）**：
  SFI≈140 下路径 MUF≈21.3 MHz > 14.1，17599 km 大圆路径长度适配=1，
  两端/中点太阳高度 −2.5°/+9.3°/+18.2°，跨晨昏线，ρ≈0.80；
  这是 5 个未取得倍数中窗口最靠前、且必须用高波段才能完成的超长路径。
- **09:10–09:45 回 40m 借北京日落灰线连拿 NAW(z3)、UK(z15)、OC(z28)、NAE(z5)**
  （40m 对 ≤11000km 路径长度适配良好，灰线亲和 0.95，ρ≈0.95）。
- 之后按 60/20 规则插入休息块，其余时间在 40m 高速率方向积累通联。

DP 计划：期望 Q≈78.5，乘数 M=3→8（新 5 个分区），规划目标总分 ≈ **628**；
值机 180 分钟 / 休息 60 分钟 / 切换 1 次；约束校验全部通过。

12000 次固定种子蒙特卡洛（Poisson 通联数 + Bernoulli 倍数命中）：

| 策略 | 期望 Q | 期望新倍数 | 期望总分 | 中位数 | P10/P90 |
|---|--:|--:|--:|--:|--:|
| **DP 倍数感知（本方案）** | 78.6 | 4.88 | **619** | 616 | 525 / 712 |
| 贪心·即时期望 Q（无视倍数） | 80.1 | 4.00 | 560 | 560 | 483 / 637 |
| 固定 40m | 80.2 | 4.00 | 562 | 560 | 483 / 644 |
| 固定 20m | 31.7 | 4.51 | 238 | 238 | 182 / 296 |

DP 用约 1.5 的期望 Q 代价（开场两个低速率 20m 槽）换得 1 个额外倍数（M 7→8 的
期望差异），期望总分比“多打几个通联”的贪心高约 **10%**，直观验证了题面论点。

---

## 3. 架构与数据流

```
                          俱乐部机房（无互联网）
 ┌──────────────────────────────────────────────────────────────────────┐
│  值机员(CLI 提问)                                                      │
│     │                                                                  │
│     ▼                                                                  │
│  rc.tac.Main (demo/ask/plan/prop/serve-model/gen-data)                 │
│     │                                                                  │
│     ├── Agent（OpenAI 工具调用客户端，java.net.http，loopback）         │
│     │     messages + tools schema ──HTTP──▶ SimModelServer             │
│     │                                      (JDK HttpServer : 临时端口   │
│     │                                       或 --port 8787)            │
│     │                                      └─ MockModelBrain 确定性    │
│     │                                         编排: overview→logs→    │
│     │                                         path×2→schedule→答案    │
│     │     ◀── tool_calls ── 本地执行 ToolRegistry ──┐                   │
│     │                                                ▼                 │
│     │   ┌──────────────────── Tool 层（真实领域逻辑）──────────────┐   │
│     │   │ propagation_overview / propagation_path                  │   │
│     │   │   └─ PropagationEngine ── SolarData(data/solar.csv)       │   │
│     │   │        ├─ Geo 大圆距离/中点                                │   │
│     │   │        ├─ SolarGeometry 太阳高度/晨昏                     │   │
│     │   │        └─ MUF/LUF/亲和/长度因子 → rho                     │   │
│     │   │ log_query ── LogBook ── data/qso_log.csv (149 条)          │   │
│     │   │ build_schedule ── Planner(DP) + PlanValidator              │   │
│     │   └────────────────────────────────────────────────────────────┘   │
│     │                                                                  │
│     └── plan 命令：Planner DP → PlanValidator → MonteCarlo(4 策略)      │
│                      → ReportWriter → output/plan.md|json|csv          │
│                                        output/current_advice.md        │
 └──────────────────────────────────────────────────────────────────────┘
```

关键设计：**模型服务与工具执行是两个进程边界**（即使内嵌也是真实 loopback HTTP
序列化协议）。仿真模型只负责“决定调什么工具、如何组织回答”，所有数字都来自本地
Java 领域引擎，不存在模型编造传播数据的可能。把环境变量 `MODEL_URL`（或
`--model-url`）指向本机 Ollama/vLLM/任何 OpenAI 兼容服务，`Agent` 即可改用真实模型，
工具与协议无需改动。

### 目录

```
workspace/
├── build.sh / run.sh / test.sh      # 编译 / 运行 / 自检（自动定位 JDK）
├── README.md
├── data/                            # 编造的仿真数据（gen-data 可复现）
│   ├── regions.csv                  # 本方台站 + 8 个目标分区（掩码 bit 顺序）
│   ├── solar.csv                    # 03:00–14:00 UTC 每 10 分钟 SFI/K
│   └── qso_log.csv                  # 05:00–08:58 UTC 共 149 条通联
├── src/main/java/rc/tac/
│   ├── Main.java                    # 命令行入口与参数解析
│   ├── json/Json.java               # 零依赖 JSON 解析/序列化/美化
│   ├── core/                        # Band/Region/Station/Qso/LogBook/
│   │                                #   SolarData/SolarForecast/Csv/
│   │                                #   DataGenerator/SimData/RadioContext
│   ├── prop/                        # Geo/SolarGeometry/PathAssessment/
│   │                                #   PropagationEngine（传播模型）
│   ├── plan/                        # Rules/SlotModel/SlotDecision/Plan/
│   │                                #   Planner(DP+基线)/PlanValidator/MonteCarlo
│   ├── agent/                       # Tool/ToolRegistry/RadioTools/
│   │                                #   SimModelServer/MockModelBrain/
│   │                                #   AnswerComposer/Agent/ToolResult
│   └── report/ReportWriter.java     # 控制台时间线 + plan.md/json/csv
├── src/test/java/rc/tac/Tests.java  # 123 项断言自检
└── output/                           # demo/plan 生成的报告与建议
```

---

## 4. 传播模型（仿真，自洽但非 ITU 正式预测）

对每条「波段 `b`（频率 f）× 地区 `r` × 时刻 `t`」路径：

1. **大圆距离** `d`：Haversine；反射点取大圆中点。
2. **太阳位置**：NOAA 精简算法算赤纬、均时差、时角，得到本方/对方/中点太阳高度角
   `e_H,e_R,e_M`；`terminatorFactor = exp(-e²/(2·7²))`，`|e|<6°` 视为灰线窗口，
   并判定 `DAY / CIVIL_TWILIGHT / NAUTICAL_TWILIGHT / NIGHT` 与跨晨昏线。
3. **MUF**：
   `foF2 = 3.2 + 0.030·SFI + 3.2·sunFactor`，
   `sunFactor=clamp((max(e_H,e_R,e_M)+12)/42,0,1)`（取路径上最受日照的控制点）；
   斜投射 `obliquity=clamp(1+d/11000,1,2.5)`；多跳惩罚 `1-0.04·(hops-1)`，
   `hops=max(1,round(d/4200))`；`MUF=foF2·obliquity·hopPenalty`。
4. **LUF**（D 层吸收）：`LUF=1.2+4.8·dayAbs·(0.45+0.55·activity)`，
   `dayAbs=clamp((sunControl+5)/25)`，`activity=clamp((SFI-60)/120)`。
5. **综合开放概率**：
   `rho = mufFactor·lufFactor·lightAffinity(b, regime)·lengthFactor(b,d)·geomag(k)`，
   各因子均截断到 [0,1]。其中：
   - `mufFactor=clamp01(0.5+(MUF-f)/3)`，`lufFactor=clamp01(0.5+(f-LUF)/2)`；
   - 光照亲和表体现“160/80 夜与灰线最强、20 白日主力、15/10 依赖高 SFI 日照”；
   - `lengthFactor` 体现低波段难以可靠完成上万公里多跳（160/80/40 的可靠距离
     约 4500/6500/10500 km，超出后线性衰减；20m 及以上全球可达）；
   - 地磁因子 `clamp(1-0.05·(K-2),0.7,1)`。
6. 判定等级：`rho≥0.72 GOOD / ≥0.52 USABLE / ≥0.32 MARGINAL / 否则 CLOSED`，
   并优先报告 `CLOSED_MUF`（频率高于 MUF）或 `ABSORBED_LUF`。

规划用速率：`q(t,b) = (5/60)·rateCeil[b]·traffic(b,t)·Σ_r w_r·rho(t,b,r)/Σw_r`，
`rateCeil` 为各波段繁忙时每小时通联上限（160:16 … 40:34、20:30 … 10:12），
`traffic` 是以波段峰值 UTC 小时为中心的高斯活跃度曲线（叠加 0.45 底噪）。
新倍数单 5 分钟专注命中概率 `pBag=min(0.85, 0.80·rho)`。

---

## 5. 规划器：约束 DP + 蒙特卡洛验证

- **离散化**：5 分钟槽，4 小时 = 48 槽（`--hours` 可调 1–8）。
- **状态** `Rules.State(band, run, streak, restRun, mask)`：
  - `band=-1` 表示休息；`run` 当前波段连续槽数（截断 2，即 10 分钟）；
  - `streak` 跨波段连续值机槽数（截断 12，即 60 分钟）；
  - `restRun` 连续休息槽数（截断 4，即 20 分钟）；
  - `mask` 8 bit，bit i 对应 `data/regions.csv` 第 i 个目标分区；初始掩码由日志
    中已出现的目标分区决定（当前 = `104 = bit3(EU)+bit5(JA)+bit6(SEA)`，M=3）。
- **合法动作**（`Rules.legalActions`，含时域边界）：
  - 休息中须 `restRun≥4` 才能上机；值机中 `streak≥12` 只能休息；
  - 换波段要求旧波段 `run≥2`（满 10 分钟）；`run==1` 时不允许转休息/再换频
    （避免新波段驻留被打断）；
  - 最后一槽不允许新切入波段；临近 60 分钟上限（streak=11）时禁止切换
    （否则新波段凑不满 10 分钟就被迫休息）——这是两条规则在边界上的真实耦合。
- **倍数转移**：每槽对未取得分区取 `pBag` 最大者；若 `pBag≥0.55`，规划确定性
  等价为“本槽拿下”并置掩码位（每槽至多一个新倍数，对应一次专注主攻）。
- **DP**：逐层前向扩展；同一状态只保留累计期望 Q 最大的节点（未来转移只依赖状态，
  Q 可加且不影响转移，故剪枝安全）；末端选 `Q·popcount(mask)` 最大者，沿父指针
  回溯 48 个 `SlotDecision`。
- **校验** `PlanValidator` 用规则状态机重放全部动作，并显式检查波段段长度与休息块长度。
- **蒙特卡洛** `MonteCarlo`：固定种子，每槽 QSO 数 ~ Poisson(q)，倍数按 pBag
  Bernoulli 命中，单次得分 `Q_total·最终M`；对 DP、即时贪心、固定 20m、固定 40m
  各跑默认 12000 次，输出均值/中位/P10/P90，证明优化在随机执行下仍占优。

> 为什么不用更复杂的随机 MDP？题面数据为仿真、时域仅 4 小时、倍数只有 5 个待取，
> 确定性等价 DP 可在毫秒级给出可解释时刻表，MC 提供诚实的随机效果评估；
> 状态/目标/约束均显式可读，便于俱乐部复核与调参。

---

## 6. 本机仿真模型服务（离线 LLM 替身）

`SimModelServer` 是一个约 150 行的 JDK HTTP 服务，暴露：

- `POST /v1/chat/completions`：请求/响应为 OpenAI Chat Completions 风格，
  支持 `messages`、`tools`、`tool_calls`、`finish_reason=tool_calls|stop`；
- `GET /healthz`。

`MockModelBrain` 的确定性策略（可视为“脚本化模型”）：

1. 无 `propagation_overview` 结果 → 调用概览（全部 6 波段 × 8 地区）；
2. 概览完成但日志不足 2 条 → **并行**调用 `log_query(multipliers)` 与
   `log_query(band_rates)`；
3. 路径详算未做 → 用「rho + 未取得分区加成 0.45 + 0.05·开放综合分」给候选打分，
   取前两个不同波段，**并行**调用 `propagation_path`；
4. 证据齐备 → 调用 `build_schedule(hours=4)` 让建议与全局计划第一动作对齐；
5. 最后由 `AnswerComposer` 把真实工具数值组织成中文结论（结论先行、数字可溯源、
   含倍数账、速率、备选、规则提醒）。

`Agent` 负责多轮协议：发请求 → 收 `tool_calls` → 本地执行工具 → 回灌
`role:"tool"` 消息（带 `tool_call_id`）→ 直到最终文本（上限 10 轮）。
`ask/demo` 默认在随机端口内嵌启动该服务；`serve-model` 可独立常驻。
设置 `MODEL_URL=http://127.0.0.1:11434/v1`（Ollama 等）后，`ask` 直接改用真实模型，
工具 schema 与执行回路不变。

手工验证协议：

```bash
./run.sh serve-model --port 8787 &
curl -s -X POST http://127.0.0.1:8787/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"messages":[{"role":"user","content":"现在该去哪个波段？"}],"tools":[]}'
# 返回第一个 tool_calls: propagation_overview {"arguments":"{}"}
```

---

## 7. 合成数据说明（题面授权“你编”）

- 锚点 `NOW = 2026-12-05T09:00:00Z`（北京 17:00，傍晚）；可用 `--now` 覆盖。
- `solar.csv`：10 分钟间隔，SFI 由 138 基底 + 周期项 + 确定性伪噪声构成
  （约 105–175，演示取 ~140 的太阳活动高年），K 指数 1–5；`SolarForecast`
  纯函数保证重新生成逐字节一致。
- `qso_log.csv`：固定种子 `0x5EED_47165L` 生成 149 条通联（开场 4 小时），
  呼号为 JA/9V/HS/YB/DL/OK/OM/HA/SP 与中国 B 前缀的虚构台；模式 SSB/CW/FT8；
  波段分布用与规划器一致的活跃度权重抽取；**刻意只让 z14/z25/z26（及国内 z24）
  出现**，z3/z5/z11/z15/z28 零通联，构成 5 个待夺倍数；最后一条固定为
  `NOW-2min` 在 40m 与 JA1KAB，锚定值机员当前波段。
- `regions.csv`：北京 B7HQ 机房坐标 + 8 个目标地区（坐标为真实城市，分区编号为
  仿真简化设定）；列表顺序即 DP 掩码 bit 位序。

---

## 8. 测试与可复现性

- `./test.sh`：编译并运行 `rc.tac.Tests`，当前 **123 项断言全部通过**，覆盖：
  大圆距离/中点、太阳高度符号与晨昏因子、MUF 对 SFI 单调性、长度适配、
  关键窗口 rho 判定、合成数据掩码结构、规则状态机全部边界（驻留/休息/疲劳/时域/冲突）、
  DP 计划合法性与故事一致性、MC 相对基线优势、JSON 往返、报告产物、
  Agent 真实 HTTP 工具回路与计划问答、healthz。
- 所有随机评估使用固定种子，结果可复现；`./run.sh demo` 退出码 0 并刷新
  `output/` 三份报告与 `current_advice.md`。
- 无网络依赖：不下载任何库；JSON/HTTP/CSV 全部用 JDK 自带能力实现。

## 9. 已知局限与可扩展点

- 传播模型是便于解释与调参的经验仿真，不是 VOACAP/ITU-R 预测；接入真实
  SFI/K（如空间天气 CSV）或真实传播库时只需替换 `SolarData`/`PropagationEngine`。
- 模型大脑是确定性脚本（评测/离线演示用）；接本地大模型后 `MockModelBrain`
  可整体替换，工具协议不变。
- 评分简化为“分区数 × 通联数、每 QSO 1 分”；真实竞赛可扩展为分波段 QSO 分值、
  DXCC 国家倍数、模式/功率加成，DP 状态与目标函数结构可直接容纳。
- 规划为开环时刻表 + MC 评估；若要在线滚动重规划，可在每个槽后用真实日志/
  传播更新重建 `SlotModel` 并重跑 DP（`Planner.optimize` 是无状态纯计算）。
