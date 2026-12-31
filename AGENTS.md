# Repository Guidelines

## Project Structure & Module Organization

BetterOutlook is a single-module Android application and LSPosed(Xposed) module.

- `app/src/main/java/io/github/buffcow/betteroutlook/` contains the Kotlin sources. `MainModule.kt` is the Xposed entry point.
- Under `hook/translation/`, add engines in `engine/` and register them in `TranslationProvider.entries`. For engines
  that need user input, add a form in `ui/form/` and register it in `EngineForm.createAll()`.
- `app/src/main/res/` contains Android resources, including default and Chinese strings.
- `app/src/main/resources/META-INF/xposed/` defines module metadata, entry classes, and package scope.
- `app/src/main/keepRules/` contains release optimization rules.
- Root and module `build.gradle.kts` files configure Gradle; dependency versions belong in `gradle/libs.versions.toml`.

Add local unit tests under `app/src/test/` and device tests under `app/src/androidTest/`, mirroring the production package
hierarchy.

## README Maintenance

- Keep `README.md` (English, primary) and `README.zh-CN.md` in sync. Link to the other language at the top of each file.
- Add one row per implemented Outlook enhancement to both feature tables. Include the feature name,
  description, and minimum Xposed API. Omit planned features and roadmap sections.
- Describe framework capabilities such as automatic hot reload under Compatibility in both languages.

## Build, Test, and Development Commands

Use the checked-in wrapper from the repository root:

- `./gradlew assembleDebug` builds a debug APK.
- `./gradlew assembleRelease` builds the optimized release variant; signing may require local Gradle properties.
- `./gradlew lint` runs Android lint and fails on errors.
- `./gradlew testDebugUnitTest` runs JVM unit tests.
- `./gradlew connectedDebugAndroidTest` runs instrumentation tests on a connected device or emulator.
- `./gradlew clean` removes generated build output.

The project targets Java 11 bytecode and uses the Gradle-managed JVM toolchain configured in
`gradle/gradle-daemon-jvm.properties`.

## Coding Style & Naming Conventions

- Follow Android Studio defaults: 4-space indentation, clear imports, and small focused classes.
- Prefer an abstraction when several implementations share a clear contract or when it isolates behavior that varies
  independently. Keep the abstraction small and focused on the shared responsibility.
- When two or more places use the same logic, prefer extracting it into a shared function or component and reusing it.
  Keep unrelated behavior separate even when the code looks similar.
- Keep package names lowercase, classes in `UpperCamelCase`, methods and fields in `lowerCamelCase`, and constants in
  `UPPER_SNAKE_CASE`.
- Always use `BuildConfig.APPLICATION_ID` for the module's application ID in code. Never hardcode the module package
  name in runtime strings, including preference names, routes, state keys, cache paths, and embedded scripts.
  Keep the Gradle `namespace`, source package declarations, imports, and Xposed entry class names explicit.
- Android resource names should stay `lowercase_snake_case`, for example `ic_launcher_round` or `backup_rules.xml`.
- Prefer updating dependency aliases in `gradle/libs.versions.toml` instead of hardcoding versions in module build files.
- In Kotlin strings containing a literal `$`, prefer multi-dollar string interpolation over escaping
  each dollar sign when the configured Kotlin version supports it. For example, write
  `$$"com.A$a"` instead of `"com.A\$a"`, using the smallest interpolation prefix that preserves the
  intended literal text.
- For Kotlin 1.9 and newer, use `Enum.entries` instead of `Enum.values()` when iterating, searching,
  or otherwise enumerating enum constants. Use `Enum.values()` only when an actual array is required
  for Java or API interoperability.
- In Kotlin, prefer `in` and `!in` when two comparisons check the same value against lower and upper bounds.
  Preserve the original boundaries with `..` for an inclusive upper bound or `..<` for an exclusive one.
  For example, write `value !in start..<end` for `value < start || value >= end`.
- Call the top-level `logDebug()` and `logError()` functions from `Logger.kt` directly. Do not pass
  logging functions through constructors unless a class genuinely requires a replaceable logger,
  such as an explicit test seam or a different logging backend.

## Commit & Pull Request Guidelines

- Follow observed Conventional Commit style: `feat:`, `fix(scope):`, `perf:`, `refactor:`, `build:`.
- Keep commits focused by module/concern; avoid mixing refactor and behavior changes.
- PRs should include: summary, affected modules, risk/rollback notes, and test evidence (commands/logs; screenshots for UI
  changes).

## Security & Configuration

- Do not commit `local.properties`, keystores, credentials, or signing values such as `androidStorePassword`.
- Review changes to `META-INF/xposed/scope.list` carefully because they alter which applications the module can affect.

## Modern libxposed Hook API

- This project uses the modern `io.github.libxposed:api` (API 102), not the legacy rovo89 hook API.
- Treat `minApiVersion` in `META-INF/xposed/module.prop` as the compatibility baseline, not the
  compile-time dependency or `targetApiVersion`. Never call a libxposed API introduced above that
  baseline without guarding it with `getApiVersion() >= requiredApi`; otherwise use a compatible
  lower-API implementation. In particular, `HookBuilder.setId()` requires API 102 and must not be
  called unconditionally while `minApiVersion` is 101.
- Do not use `XposedHelpers`, `XposedBridge`, `XC_MethodHook`, `XC_MethodReplacement`, or `MethodHookParam`.
- Use direct reflection for stable, unobfuscated names. Resolve obfuscated classes, methods, and fields
  in Outlook and its bundled SDKs through the shared `DexKitResolver` during hook installation.
  Never hardcode obfuscated names in lookups, comparisons, or fallbacks. Anchor each `DexKitFinder`
  to stable signatures, strings, or code references and require a unique match. Validate cached
  descriptors against the expected owner and signature. Skip the affected hook if resolution fails.
  Use the same cache-first resolution on cold start and hot reload. Invalidate the cache when the
  Outlook base or split APK fingerprint changes. Load DexKit lazily and scan only for missing or
  invalid descriptors. Persist validated updates atomically when the installation finishes.
- Register the resolved `Method` or `Constructor` through `HookRegistry.intercept()` using
  `hooks.intercept(hookId, target) { chain -> ... }`.
  Keep direct `hook(target).intercept(...)` calls inside `HookRegistry` so API 101 uses ordinary hooks.
- Give each logical hook a unique, stable ID such as `inbox.ads.placement`. Keep it consistent across
  releases and independent of obfuscated class names, method names, and localized labels.
- For ordinary application hooks, prefer `onPackageReady()` and load target classes with
  `param.classLoader`. Use `onPackageLoaded()` and `param.defaultClassLoader` only when the hook must
  be installed before `AppComponentFactory` creates the final application class loader.
- Use code before `chain.proceed()` for before-call behavior and code after it for after-call behavior.
  The interceptor lambda's final value is the hooked call's result.
- To replace a method completely, return the replacement value without calling `chain.proceed()`.
- `chain.args` is immutable. To change arguments, create a new argument array and pass it to
  `chain.proceed(newArgs)`. Use `chain.thisObject` for the receiver of an instance method.
- To bypass every hook and invoke the original implementation, use
  `getInvoker(method).setType(Invoker.Type.ORIGIN)`. The default invoker uses the full hook chain and
  must not be treated as an original-method call.
- Keep the returned `HookHandle` when later unhooking or atomic replacement is required, and call
  `unhook()` to remove it.
- Use `ExceptionMode.PASSTHROUGH` when hook exceptions must reach the caller, especially while
  debugging; otherwise retain the configured/default protective behavior.

## Hot Reload (API 102+)

- Keep initial loading and hot reload on the same `MainModule.installHooks()` path. Pass the shared
  `HookRegistry` for that installation to each `HookInstaller`.
- Create one `DexKitResolver` per installation and close it after the installers finish. Let the
  incoming module resolve its own targets. Do not gate reload on a DexKit cache preflight or
  transfer resolver state between module generations. Never use SDK probes, member enumeration,
  or old hook handles to discover missing targets.
- In `onHotReloading()`, accept reload only when Outlook's main process and class loader are ready.
  Decline while settings, translation, or mark-read confirmation is active.
  Stop module-owned workers and unregister external callbacks before accepting. Save only Outlook's
  class loader. Objects created by the old module can keep its class loader alive.
- In `onHotReloaded()`, reinitialize the module and restore Outlook's loader because startup callbacks
  are not replayed. Pass `oldHookHandles` to the shared installation path. Avoid calling
  `super.onHotReloaded(param)` because it removes the old hooks before they can be replaced.
- Let `HookRegistry` atomically replace hooks when both ID and executable match. Register new targets
  by ID and call `removeObsoleteHooks()` in `finally` after all installers have run.

## Agent-Specific Instructions

- Do not delete the comments of my original code
- After code changes, run `./gradlew lint --rerun-tasks --console=plain "-Pkotlin.incremental=false"`
  from the repository root. Do not run other Gradle tasks.
- Check both the console output for Kotlin compiler warnings (`w:`) and the Android Lint report
  at `app/build/reports/lint-results-debug.txt`, even when the build succeeds.
- Do not run automated tests (unit, integration, or instrumentation).
- For additional validation, provide the exact commands for a human maintainer to run instead of executing them.
- All changes must be based on the latest current file state; do not rely on previous patches or assumptions.
- User’s current code is the source of truth and takes precedence by default.
- If a new instruction conflicts with existing code, modify only the necessary parts to satisfy the instruction while preserving
  all non-conflicting user changes.
- Do not overwrite or revert user modifications unintentionally; avoid full-file rewrites unless explicitly requested.
- Must provide detailed English KDoc/Javadoc documentation for all public APIs in interface class.
- When touching the same Kotlin/Java object or View **multiple** times in one local block, use Kotlin scope functions such as
  `apply`, `run`, or `with` by default when setting or reading multiple properties.
