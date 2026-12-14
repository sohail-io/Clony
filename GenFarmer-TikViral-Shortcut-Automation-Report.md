# GenFarmer workflow for TikViral shortcut confirmations

## Goal

Automate the repeated Android launcher **Add** confirmation shown when TikViral creates clone shortcuts. Keep one separate home screen shortcut for each clone, while replacing hundreds of manual taps with one GenFarmer workflow run per phone or device group.

This automates the confirmation screen. It does not grant TikViral a permanent Android permission to pin every future shortcut.

## Recommended design

Build a reusable GenFarmer automation Mini-App or scenario that waits for a recognized launcher shortcut prompt, confirms it once, verifies that it closed, and repeats until it has confirmed the requested number of shortcuts.

GenFarmer describes its automation tools as supporting drag-and-drop actions, OCR, image recognition, conditional logic, and control across multiple devices. Use the matching controls in your installed version; exact block names may vary. [GenFarmer Automation](https://genfarmer.com/automation/?currency=USD)

## Workflow inputs

Provide these inputs when starting a run:

- **Expected shortcut count:** the number of clones being created on that phone.
- **Prompt timeout:** how long the workflow should wait for the next launcher confirmation before reporting a timeout.
- **Device profile:** the launcher, Android version, screen size, display scaling, and language used by that group of phones.

Keep the expected count as a hard limit. Do not allow the workflow to continue tapping after it reaches that count.

## Automation sequence

1. **Prepare the phone.** Confirm that it is online, unlocked, awake, and using the launcher profile this workflow was made for. Open TikViral and leave it ready for the clone batch.
2. **Start the GenFarmer workflow before starting clone creation.** This lets the workflow see the first prompt as soon as it appears.
3. **Wait for a launcher shortcut confirmation.** Match the prompt context and its **Add** control. Depending on the launcher, the prompt may say “Add to Home screen” or use other wording. Capture a reference screen for each supported launcher and language.
4. **Validate the prompt before tapping.** Require a launcher pin/shortcut prompt marker and an enabled **Add** button. If practical, also record the displayed clone label or icon. If clone labels are inconsistent, do not use the label as the only identity check; record it for troubleshooting and rely on the active clone batch plus the launcher prompt context.
5. **Tap Add once.** Prefer a text/OCR target. Use an image target if OCR is unreliable. Use coordinates only as a last resort, calibrated separately for each device profile.
6. **Wait for confirmation to finish.** Count the shortcut only after the prompt disappears and the launcher returns to its normal screen or the next expected confirmation appears. If available, verify the new shortcut on the home screen.
7. **Repeat sequentially** until the confirmed count equals the expected count.
8. **Stop safely on unexpected UI.** If an unknown dialog appears, the button is missing/disabled, or the prompt does not close, stop without tapping. Save a screenshot and report the device and last detected label.

A compact flow is:

```text
Start with expected_count
  → wait for recognized launcher shortcut prompt
  → if prompt and Add control match: tap Add once
  → wait for prompt to close
  → record success and increment confirmed_count
  → repeat while confirmed_count < expected_count
  → otherwise stop and report totals

If the screen is unrecognized or a timeout occurs:
  → do not tap
  → save screen and report the failure
```

## Recognition safeguards

- Do not use a rule that taps every button named **Add**. The tap must be conditional on recognizing the launcher shortcut prompt.
- Do not use a fixed tap loop without checking that each prompt appeared and closed.
- Debounce each tap: wait for the current prompt to disappear before accepting another one. This prevents repeated taps on a stale screen.
- Save an image of any unmatched prompt so the recognition profile can be updated deliberately.
- Use separate templates or profiles for different launcher versions, languages, orientations, and display sizes.

GenFarmer’s public site says its image recognition scans approximately once per second, so include prompt-detection and screen-transition time in the expected run time. Measure the actual pace during the pilot rather than assuming a fixed shortcuts-per-minute rate. [GenFarmer homepage](https://genfarmer.com/)

## GenFarmer implementation options

### No-code workflow

In GenFarmer Automation, create a reusable scenario using the available wait/detect, OCR or image recognition, conditional, click, loop/count, and reporting actions. If the editor does not provide a loop/count block, use a supported custom task or run a one-confirmation scenario repeatedly from a controlled sequence.

### ADB or custom task fallback

GenFarmer’s help center describes ADB connections and custom tasks. If your setup exposes Android UI text or accessibility selectors, use a selector for the recognized launcher dialog and the **Add** control. Fall back to OCR/image matching if the launcher does not expose a stable selector. Avoid relying on raw screen coordinates across mixed device models. [GenFarmer help center](https://genfarmer-support.gitbook.io/genfarmer-eng)

## Phone-farm rollout

1. **Pilot one phone:** create two or three clones and confirm that each prompt is recognized, only one tap occurs per prompt, and the final count matches.
2. **Pilot a small group:** run the same workflow on several phones with the same launcher/device profile. Confirm that one phone’s prompt does not affect another phone’s count or state.
3. **Expand by matching device groups:** keep separate recognition profiles for materially different launchers, Android builds, languages, or screen configurations.
4. **Review run summaries:** track device ID, expected count, confirmed count, elapsed time, detected labels, timeouts, and screenshots for failures.

Run confirmations one at a time on each phone. Android’s shortcut API leaves the handling of previous pending requests to the default launcher, and the launcher may ignore earlier pending requests when several are sent close together. Running the workflow on different phones in parallel is compatible with this per-phone sequential handling. [Android ShortcutManager documentation](https://developer.android.com/reference/android/content/pm/ShortcutManager)

## Android limits and alternatives

Android’s `ShortcutManager.requestPinShortcut()` sends the request to the default launcher, which asks the user for approval. A `true` return value means the launcher supports pinning; it does not mean the shortcut has been pinned. There is no ordinary one-time app permission that approves all later shortcut requests. [Android ShortcutManager documentation](https://developer.android.com/reference/android/content/pm/ShortcutManager)

Changing TikViral into the default home app does not, by itself, grant that permission. A launcher-level solution would require a launcher that handles pin requests itself. For this phone-farm setup, GenFarmer’s guarded screen workflow is the lower-change approach.

This report covers pinned **shortcuts**. If a particular clone flow instead requests a home-screen **widget**, create a separate recognition profile for the widget prompt; Android exposes widget pinning through a separate launcher request. [Android AppWidgetManager documentation](https://developer.android.com/reference/android/appwidget/AppWidgetManager)

## Completion criteria

The workflow is ready to scale when a pilot run:

- Confirms exactly the requested number of shortcuts.
- Taps only after recognizing the launcher shortcut prompt.
- Never taps twice on the same prompt.
- Stops without tapping when it encounters an unknown screen or timeout.
- Produces a per-device success/failure summary and useful screenshots for failures.

## References

- [GenFarmer Automation](https://genfarmer.com/automation/?currency=USD)
- [GenFarmer help center](https://genfarmer-support.gitbook.io/genfarmer-eng)
- [Android ShortcutManager](https://developer.android.com/reference/android/content/pm/ShortcutManager)
- [Android AppWidgetManager](https://developer.android.com/reference/android/appwidget/AppWidgetManager)
