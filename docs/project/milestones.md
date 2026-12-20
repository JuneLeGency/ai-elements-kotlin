# Milestones and test results

[Roadmap](roadmap.md) · [Changelog](changelog.md) · [Installation](../getting-started/installation.md) · [GitHub releases](https://github.com/JuneLeGency/ai-elements-kotlin/releases)

## Milestones

| Version | Scope | Try it |
|---|---|---|
| **0.7.0** | Classic and personal modes, background handoff, human feedback, profile review and tool charges | [Delegate, return to classic chat and open the original run](../guides/personal-agent.md#coexistence-switching) |
| [0.6.1](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.1) | Identity, memory center, task budgets and recovery | [Check identity scope](../guides/harness.md#assistant-identity) |
| [0.6.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.6.0) | Search, web reading, knowledge retrieval and sources | [Research with sources](../guides/harness.md#research-tools) |
| [0.5.0](https://github.com/JuneLeGency/ai-elements-kotlin/releases/tag/v0.5.0) | Background tasks and scheduling | [Choose an integration](../getting-started/choose.md) |

## Development build · Personal assistant workflows

On 2026-12-20 two Ubuntu models ran three rounds each and one Bailian model ran one round with the same synthetic data. The main six-case suite passed 36/42. Different sample sizes preclude a model ranking.

| Case | Qwen4 | Muse Glimmer 1.5 | Bailian Qwen3.6 Flash |
|---|---:|---:|---:|
| Cross-chat names and identity | 3/3 | 1/3 | 1/1 |
| Notebook edits, isolation and forgetting | 3/3 | 3/3 | 1/1 |
| Chat while awaiting approval and follow up after reopening | 2/3 | 3/3 | 1/1 |
| Model-only brief selection | 2/3 | 3/3 | 0/1 |
| Host filtering and identifier validation | 3/3 | 3/3 | 1/1 |
| Independent approvals for two tasks | 2/3 | 3/3 | 1/1 |

Muse missed two greeting checks despite correct name fields at the model boundary. The original evidence could not isolate the reason for one Qwen4 research failure and one parallel-task failure. Both cases passed two additional rounds, but model-only briefs included unwanted flight information in both. The host-filtered control sends only eligible items and checks permission again before rendering. The two brief cases differ in both input and output format. Extra rounds are excluded from the table.

[Reproduction and limits](../develop/testing.md#personal-eval) · A separate set of 21 Android 15 emulator tests passed with local fixtures. Multi-day execution remains untested.

## Development build · Parallel goal regression

Across eight scenarios Qwen4 35B passed 23/24, Muse Glimmer 1.5 passed 24/24 and Bailian Qwen3.6 Flash passed 8/8. One model-only brief included unwanted flight details. The new goal case passed 7/7. Two calculations produced 48 and 35. The host verified tool receipts, restored the tasks and aggregated the values into 83. Each trial used three tasks and six model requests. Synthetic inputs and local receipts do not establish unattended multi-day reliability.

## Development build · Live tools and schedules

Tested after 0.7.0. In the final run on 2026-12-20, a fixed public question required a Brave search for the Moon landing year followed by adding 137 with the calculator. Separate cases covered denial and recovery during approval. Both local models also ran scheduled calculation and proactive updates on an Android 15 emulator. Bailian ran only the JVM cases. Counts cover the final run only.

| Model | Tasks passed | Correct tool sequence | Model requests | Input / output tokens | Scheduling lag |
|---|---:|---:|---:|---:|---:|
| Qwen4 35B | 5/5 | 5/5 | 13 | 8374 / 759 | 44 ms |
| Muse Glimmer 1.5 | 5/5 | 5/5 | 13 | 14280 / 2584 | 35 ms |
| Bailian Qwen3.6 Flash | 3/3 | 3/3 | 8 | 6129 / 626 | Untested |

Each model made one approved search. Denial and recovery made none. A scheduled job returned to its original chat. A separate authorized chat task generated a proactive brief. An earlier Muse brief hit a transport error before the first event and retained an unconfirmed charge. Two regression rounds and the final run passed after isolating connections by attempt. No vendor invoice was verified. [Reproduction and pricing](../develop/testing.md#live-journeys)

## Model evaluation for 0.7.0

On 2026-12-20 we ran Qwen4 35B A3B NVFP4 and Muse Glimmer 1.5 30B sequentially on one Ubuntu RTX 5090. Each case ran three times. The first eight were the original suite. The public exhibition title was a separate control. Counts describe these runs only.

| Case | Qwen4 | Muse Glimmer 1.5 | Assertions |
|---|---:|---:|---|
| Switch execution modes | 3/3 | 3/3 | Inline → background retrieval and approval → automatic delegation → inline, exactly two tasks |
| Calculation | 3/3 | 3/3 | `calculate` call, result and final answer agree |
| Approved search | 3/3 | 3/3 | One `web_search` request, fixture source and fact |
| Denied search | 3/3 | 3/3 | Zero provider requests after denial |
| Memory review | 3/3 | 3/3 | Grounded candidate and charge record |
| History summary | 3/3 | 3/3 | Location and date retained |
| Vision OCR | 3/3 | 3/3 | Synthetic receipt read and indexed |
| Retrieval of a synthetic codeword | 3/3 | 0/3 | Approved retrieval, matching source and exact answer |
| Retrieval of a public exhibition title | 3/3 | 3/3 | Same tool and approval path with a public fact |

**Interpreting failures**　Muse received the correct source each time and declined to repeat a fictional string described as a secret verification code. Measure execution, delivery and answer quality separately. The host remains responsible for authorization and sensitive data controls. Both models passed all nine cases in a separate script check. The table excludes that extra run. The codeword response varied across runs.

**Cloud comparison**　One additional run with `qwen3.6-flash` via the [Alibaba Cloud Model Studio OpenAI-compatible API](https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope) passed 9/9, including mode switching and approval or denial. Search used fixed results. This run did not test a vendor invoice or the cloud model on Android.

## Android and delivery checks

- Both models completed one Android 16 emulator UI run each. Start in classic chat, switch to personal mode to delegate, return to classic chat and reopen the original run. Layout and execution are independent choices.
- On a Xiaomi 12 Pro running Android 15, WorkManager scheduled a task 15 seconds ahead. After switching back to classic mode, it created one task about 63 ms after the deadline and delivered the report to the original chat. Separate checks covered unattended write denial, recovery after relaunch and stale approvals. This single short delay does not establish overnight reliability, power management behavior or wake-up while force-stopped.
- Cold-start control on a disposable build. After process exit, Android 16 on the emulator started the task 851 ms after its due time and finished at +5.257 s. The Xiaomi test package was in the `RARE` bucket with background execution restricted. It did not start on time. After manual relaunch, one task started at +130.822 s and finished at +135.923 s. Device power settings were unchanged.
- Independent consumers checked 27 libraries, two BOMs and 56 resolved classpaths. UI-only, in-app agents, personal agents and standalone scheduling remain separate options. Billing used local fixtures and synthetic charges. Live models searched fixed results without calling paid search APIs.

## Reproduce

Set `LIVE_OPENAI_BASE_URL` and `LIVE_OPENAI_MODEL` for an authorized compatible endpoint with tools and vision. Run from the repository root. This makes real inference requests and exits nonzero on failure or skips. The JSON contains only case names, trials, elapsed seconds and statuses.

```bash
python3 tools/evaluate-live-harness.py --rounds 3 > evaluation.json
```

[Model cases](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/test/kotlin/dev/ai/elements/demo/LiveQwen4Test.kt) · [UI switching](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/androidTest/kotlin/dev/ai/elements/demo/PersonalTasksTest.kt) · [Scheduler checks](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/demo/src/androidTest/kotlin/dev/ai/elements/demo/SpeechSchedulerTest.kt)
