# What is where

700 tracked files. The numbers are the count in each directory, so a change can be placed before it
is made. Owners are in [docs/owners.yml](docs/owners.yml); read that before editing a file another
area owns.

```
Nabd-Skydive/
├── build.gradle.kts            one module, three flavours: typed, assistant, control
├── settings.gradle.kts         the module name only
├── gradle.properties           versionCode 12, versionName 0.7.0-beta.1
├── gradlew, gradlew.bat        not executable in the repo; call `gradle`, or `bash gradlew`
├── keys/nabd.jks               the fixed signing key: every build installs over the last
├── smoke.py, test_smoke.py     drives the typed demo on a fresh emulator through adb
│
├── .github/                    9 files
│   ├── workflows/build.yml     tests and lint, then assemble control release, then publish
│   ├── workflows/emulator.yml  one goal on a real key, on an emulator, with frames and timings
│   ├── goal-on-emulator.sh     installs, asks for the key once, runs the goals, collects evidence
│   ├── prepare-emulator.sh     upstream's first-boot recovery for a stuck emulator
│   └── tap.py                  taps the one view with a resource-id, for the first-run screens
│
├── src/main/                   88 files: the shared app — HomeScreen, MainActivity, voice,
│                               quick access, suggestions, web search, drawing
├── src/control/                215 files: the control flavour, the only one that ships
│   ├── AndroidManifest.xml     accessibility service, overlay, foreground services
│   ├── kotlin/dev/freedive/
│   │   ├── NabdKey.kt          the key, sealed with the phone's keystore, and the model pin
│   │   ├── ModelSettings.kt    the one screen that asks for the key (was the 867-line picker)
│   │   ├── ControlService.kt   the accessibility service, the orb, the overlay, the chat
│   │   ├── ControlActivity.kt  the home screen he opens
│   │   ├── AgentRun.kt         the loop: read the screen, ask the model, act, verify
│   │   ├── AgentScreen.kt      what the model is shown, and what it may not see
│   │   ├── AgentAction.kt      one action per turn, and what each one needs to be safe
│   │   ├── PlannerClient.kt    the request and the reply, one request per turn
│   │   ├── PlannerJson.kt      the planner contract, strict parsing, the prompt
│   │   ├── ControlTree.kt      the accessibility tree, labels, targets, windows
│   │   ├── Live*.kt            the live video conversation (WebRTC)
│   │   └── Pip*.kt             the floating bubble, the panels, the settings pages
│   └── res/values/             English strings and ids; values-zh-rCN translates the shared ones
│
├── src/assistant/              43 files: the assistant flavour (voice session, guide, pill)
├── src/androidTest*/           91 files: instrumentation suites per flavour
│   ├── androidTestControl/     the control suite, including AgentDeviceTest on a real device
│   └── androidTestTyped/       the typed suite, including the demo journeys
├── src/test*/                  97 files: JVM unit tests, including the planner contract
├── eval/                       14 files: the synthetic evaluation harness and its fixtures
├── docs/                       30 files: what ran on a phone, timings, languages, owners
├── art/                        11 files: the cursor renders and the pip artwork
└── website/                    90 files: the launch page, which is not deployed from this repo
```

## The four files that decide what happens

| Question | File |
| --- | --- |
| What does the app ask for on first launch? | `NabdKey.kt`, `ModelSettings.kt` |
| Which model, and what if Google retires it? | `NabdKey.kt` (`NabdModel.pick`) |
| May it act on the screen, and does it plan while he speaks? | `AgentPreferences.kt` |
| What is published, and after which checks? | `.github/workflows/build.yml` |
