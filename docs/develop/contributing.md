# Contributing

Read [Open protocols only](../concepts/open-protocols.md) first: the library follows public
specifications exactly and never invents wire formats. The binding rules for humans and AI agents
are in `AGENTS.md` at the root of the repository.

## Conventions

- Run `./gradlew apiCheck testDebugUnitTest lintDebug` before submitting changes. Android tests reset sample data. Select a [disposable test environment](testing.md) with `ANDROID_SERIAL`.
- **Elements** follow Material 3 Expressive: theme colors and shapes only, 48 dp touch targets
  (`Modifier.compactIconButton()`), the `AiSpacing` / `AiType` tokens, content descriptions for
  icons, `@Immutable` models. Elements render the chat model only; see
  [Architecture](../concepts/architecture.md#ui-elements-are-protocol-independent).
- **Icons** are Material Symbols Rounded. Use `AiIcons.X` and run `python3 tools/generate-icons.py`
  to generate the icons in use.
- **Strings** are resources with an `ai_` prefix in `ai-elements-ui`, translated into every shipped
  language (`values`, `values-zh-rCN`, `values-zh-rTW`, `values-ja`).
- **Public API** changes need a CHANGELOG entry; keep defaults source-compatible where possible.
- **Protocol changes** come with a recorded fixture test, and a live test when the reference server
  can exercise them.
- **Documentation**: code on this site comes from `demo/src/main/kotlin/…/samples/DocsSamples.kt`
  through `--8<--` sections, so it compiles with the Demo.
- **Secrets** never appear in logs, exceptions or test output.

## Documentation and screenshots

Update matching pages in `docs/` and `docs/zh/` together. Keep code fences and snippet references identical. Component pages come from the gallery data. Maintain Chinese usage text in `tools/component-usage.zh.json`. Run `python3 tools/check-doc-parity.py` for a quick check.

Use the [Compose capture workflow](testing.md#bilingual-landing-screenshots) for homepage images. Chat and the task center each have two languages and two themes. Check the images, language switcher and API links in the [bilingual preview](testing.md#bilingual-documentation-and-preview) before submitting.
