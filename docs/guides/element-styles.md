# Element styles

Open **Settings → Appearance → Element style** in the [Demo](../develop/demo-app.md). Or use the palette button next to the filters in **Components**. Both controls update the same preference. Try switching with a draft or approval open. The conversation stays in place.

**Available in 0.5.0.** Follow [Installation](../getting-started/installation.md). No additional styling dependency is required.

The development build adds `AiElementSlot.Timeline`. Override it with `withSurface` for the whole timeline, including its active and completed states. If absent, active timelines use the Task surface and receipts use Report. The same run keeps its expansion when the theme changes.

## Compare the same conversation

These are native Compose renders of a sample conversation with one palette, font scale and screen width. Select a theme, then open any image at full size.

=== "Light"

    <div class="aie-looks" markdown>
    <figure markdown>

    [![Plain light theme with a user message, task, approval and composer](../assets/screenshots/styles/plain-light-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/plain-light-en.webp)
    <figcaption>Plain</figcaption>
    </figure>
    <figure markdown>

    [![Bloom light theme with a user message, task, approval and composer](../assets/screenshots/styles/bloom-light-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/bloom-light-en.webp)
    <figcaption>Bloom</figcaption>
    </figure>
    <figure markdown>

    [![Ink light theme with a user message, task, approval and composer](../assets/screenshots/styles/ink-light-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/ink-light-en.webp)
    <figcaption>Ink</figcaption>
    </figure>
    <figure markdown>

    [![Mist light theme with a user message, task, approval and composer](../assets/screenshots/styles/mist-light-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/mist-light-en.webp)
    <figcaption>Mist</figcaption>
    </figure>
    </div>

=== "Dark"

    <div class="aie-looks" markdown>
    <figure markdown>

    [![Plain dark theme with a user message, task, approval and composer](../assets/screenshots/styles/plain-dark-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/plain-dark-en.webp)
    <figcaption>Plain</figcaption>
    </figure>
    <figure markdown>

    [![Bloom dark theme with a user message, task, approval and composer](../assets/screenshots/styles/bloom-dark-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/bloom-dark-en.webp)
    <figcaption>Bloom</figcaption>
    </figure>
    <figure markdown>

    [![Ink dark theme with a user message, task, approval and composer](../assets/screenshots/styles/ink-dark-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/ink-dark-en.webp)
    <figcaption>Ink</figcaption>
    </figure>
    <figure markdown>

    [![Mist dark theme with a user message, task, approval and composer](../assets/screenshots/styles/mist-dark-en.webp){ loading=lazy width="300" }](../assets/screenshots/styles/mist-dark-en.webp)
    <figcaption>Mist</figcaption>
    </figure>
    </div>

| Preset | Use it for | What changes |
| --- | --- | --- |
| Plain · `AiElementStyles.Plain` | Existing integrations | Original component defaults. No style provider is required. |
| Bloom · `AiElementStyles.bloom()` | A personal assistant | Strong user bubbles, tonal task icons, a raised composer and generous turn spacing. |
| Ink · `AiElementStyles.ink()` | Long traces or a coding workspace | Crisp outlines, compact spacing and a high-contrast bubble. |
| Mist · `AiElementStyles.mist()` | Layered cards | Continuous corners, fine highlights and low elevation. Text and approvals sit on solid surfaces. |

New Demo installs start with Bloom. Upgrades without a saved preference use Plain. Your library consumer always starts with the original defaults. The Demo keeps style separate from light mode, dynamic color, contrast, fonts and text size.

## Apply a style at the screen boundary

Use `dev.ai.elements.ui.theme` for styles, `dev.ai.elements.ui.chat` for elements and `dev.ai.elements.core.chat` for the controller and task view. The UI artifact already brings in the chat model.

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:style-chat"
```

Resolve the preset **inside** the active Material theme. Keep the same controller and composition when switching. Material buttons, menus and form controls inherit the scoped typography and shapes. Embedded web pages, images, video, ANSI output and explicitly styled generated content retain their own colors.

## Override one component

```kotlin
--8<-- "demo/src/main/kotlin/dev/ai/elements/demo/samples/DocsSamples.kt:style-card"
```

Start with `LocalAiElementStyle.current` to retain surrounding overrides. Pass null to `withSurface` to use a component's own Material defaults. Create a top-level `val ProjectCard = AiElementSlot()` for an app-owned renderer. Use the same key when calling `withSurface` and reading `LocalAiElementStyle.current[ProjectCard]`. The [UI-only consumer](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/samples/published-consumer/ui-only/src/main/kotlin/MainActivity.kt) applies a task style without installing a task engine.

## Choose an extension point

| Need | API |
| --- | --- |
| Brand colors, system palette, fonts and contrast | `AiElementsTheme` |
| Shape and type defaults for a subtree | `withMaterial` |
| Message body and turn spacing | `withConversation` |
| Bubbles, input and suggestions | `UserBubble`, `Composer`, `Suggestion`, `Hero` |
| Tasks, reports, tools, decisions and plans | `Task`, `Report`, `Tool`, `Approval`, `Plan` |
| Cards and previews | `Form`, `Code`, `Developer`, `Diagram`, `Generated`, `Media` |
| Icons for prompt shortcuts | `LocalSuggestionIcon` |
| Replace a tool or data component | `LocalAiElementsRenderers` |

For a known, quiet backdrop you can opt into `AiElementStyles.mist(translucentComposer = true)`. This changes only the input background opacity. It never captures or blurs screen content. Keep the opaque default over photos and for high contrast. Keep labels and icons alongside status colors. Recheck light, dark, large text, narrow screens and screen reader focus after a custom override.

[Renderers and links](customizing.md) · [Task queue and trace](../components/agent-structure.md#agent-work-queue) · [Code review](../components/content.md#code-review) · [Design and verification notes (Chinese)](https://github.com/JuneLeGency/ai-elements-kotlin/blob/main/design/material-element-styles.md)
