<div align="center">

# Sera

**Privacy-First Native Android Skincare, Hair & Grooming Hub: Smart Routine Coach, Hydration Pulse, Offline INCI Analyzer & Dual-ONNX On-Device Face/Hair Check-In**  
*Zero Telemetry • 100% On-Device Computer Vision • 100% In-App CameraX • Material 3 Expressive (120Hz)*

[![Version](https://img.shields.io/badge/Release-v4.0.0-2D5A4B?style=for-the-badge&logo=github&logoColor=white)](https://github.com/kicsirigo/SelfCare/releases/tag/v4.0.0)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Tests](https://img.shields.io/badge/Tests-93%20Passing-2EA043?style=for-the-badge&logo=checkmarx&logoColor=white)](#testing)
[![Privacy](https://img.shields.io/badge/Privacy-100%25%20Local%20DB-0F172A?style=for-the-badge&logo=shield&logoColor=white)](#privacy--permissions)

</div>

---

## Overview

**Sera** (`v4.0.0`, `applicationId = com.sera.app`, `namespace = com.selfcare.app`) is a privacy-first native Android skincare, hair, and grooming app built with **Kotlin**, **Jetpack Compose**, **Material 3 Expressive (120Hz)**, **Room (`v8`)**, **CameraX**, **bundled offline ML Kit**, and **Dual-ONNX Runtime**. Refocused into a lean **4-tab** experience (`Routine`, `Check-In`, `Shelf`, `Trends`) with a **Botanical Apothecary** visual identity, Sera pairs daily routine coaching and hydration tracking with an offline INCI ingredient engine, an optional AI Coach, and 100% on-device face & hair analysis — with **zero ads, zero first-party analytics, zero cloud save, and zero background data collection**. Your check-in selfies never leave your device, and every network request happens strictly on your tap.

---

## Screenshots

<div align="center">

| Today Hub & Routine | Face & Hair Check-In | Product Shelf & INCI | Personal Trends |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/v400_real_01_today_hub.png" alt="Today Hub, Routine Coach & Hydration Pulse - Botanical Apothecary AMOLED" width="190" /> | <img src="docs/screenshots/v400_real_02_face_hair_checkin.png" alt="Dual-ONNX Face & Hair Check-In with T-Zone Shine & 4-Zone Blemish Map" width="190" /> | <img src="docs/screenshots/v400_real_03_shelf_inci.png" alt="Product Shelf & Offline INCI Conflict Engine" width="190" /> | <img src="docs/screenshots/v400_real_04_trends.png" alt="Personal 7d/30d Trends, T-Zone Shine & 4-Zone Blemishes" width="190" /> |

</div>

---

## Key Features

### Today Hub, Smart Routine Coach & Hydration Pulse (`Routine` Tab)
- **Unified Hero Card & Live Progress Ring** — Centered `HeroScoreRing` updates live whenever any product is checked or unchecked, paired with 3-period status chips (`Morning`, `Evening`, `Hair`), exact `HH:mm` completion timestamps, and an animated streak pill.
- **Today Pulse Mini-Bar** — Glanceable daily hydration progress (`ml / target ml`) with a 1-tap `+250 ml` water log button and a live shave countdown right on the home tab.
- **Smart Skincare Step Ordering + Clean `Edit` Mode** — Automatically orders skincare steps (Cleanser → Treatment → Moisturizer → SPF) with calm numbered step badges during daily check-offs; tap `Edit` to reveal `↑` / `↓` reorder arrows (120Hz spring `animateItem`) and inline product rename pencils.
- **1-Tap Product Nickname / Rename & Live INCI Conflict Guard** — Rename any product inline (pencil icon), toggle clear `Done` / `To do` states, and see active ingredient conflicts before applying.
- **Custom Daily Habits (`+ Add`) & Local Reminders** — Track Teeth, Shower, Lip Balm, and custom habits with automatic midnight rollover and optional `AlarmManager` notifications (including morning/evening routine and hydration reminders, plus a configurable Daily Water Target slider in Settings).

### 100% Offline ML Kit + Dual-ONNX Face, Stubble & Hair Check-In (`Check-In` Tab)
Runs two INT8-quantized ONNX models alongside bundled ML Kit 468-pt `FaceMesh` and `SelfieSegmentation` — completely offline with **5 major CV & runtime upgrades**:
1. **Single-Rotation Live Framing, Pose, Distance & Blur Coach (`LiveFaceGuidance`)** — Evaluates downscaled upright frames in one FaceMesh pass for head roll (`±8°`), yaw symmetry, face-height framing distance (`TOO_CLOSE` / `OK` / `TOO_FAR`), and Laplacian sharpness (`MIN_SHARPNESS_VARIANCE`), showing a concise camera HUD chip and ready lock.
2. **`ImageNormalizer`, Head-Roll Deskew & Real `LightingAssessment`** — Rotates upright and deskews head roll (`-rollDegrees` for `1.5°..35°` tilt) before ROI extraction, computes pre-normalization `LightingQualityChecker` scores (`TOO_DARK`, `TOO_BRIGHT`, `UNEVEN` non-blocking HUD hints), and applies damped Gray-World white-balance normalization (`damping = 0.40`, per-channel gain clamped to `[0.82, 1.22]`) for CIELAB skin metrics.
3. **Specular Glare Masking & T-Zone Shine / Oiliness (`tZoneShineScore`)** — Excludes specular glare pixels (`L* > 90` with low chroma `<= 12`) from redness, texture, and mean Lab calculations, while measuring T-Zone (forehead + nose bridge) vs. cheek shine as an interpretable `tZoneShineScore` (`0f..1f`).
4. **4-Zone Blemish Map (`FOREHEAD`, `LEFT_CHEEK`, `RIGHT_CHEEK`, `CHIN`)** — Maps `OnnxAcneDetector` (`acne_detector_int8.onnx`, 11.5 MB YOLOv8s INT8) NMS spot centers against crop-relative FaceMesh eye/mouth/midline landmarks, with matching zoned CIELAB fallback (`computeBlemishMetricsByZone`) when ONNX is unavailable.
5. **Dual-ONNX `warmUp()`, XNNPACK Execution Provider & Dynamic Threading** — Pre-warms both `acne_detector_int8.onnx` and `skin_signals_int8.onnx` (5.3 MB 4-Head EfficientNet-B0 INT8, fused via `SkinSignalsHybridFusion`) on `Dispatchers.IO` when `CheckInScreen` opens, using ONNX Runtime's XNNPACK execution provider with automatic CPU fallback and dynamic `2..4` intra-op threads.
- **Directional Sobel Stubble Detection & Shave Reminder** — Measures lower-jaw stubble density on-device (`computeStubbleScore`), tracks days since your last shave with 1-tap **"Just Shaved"**, and alerts you at your configurable 1–14 day interval.
- **Multi-Zone Face & Hair CV (`FaceMetricCalculator` + `HaircutTracker`)** — Evaluates Under-Eye Dark Circles ($\Delta E / \Delta L^*$), Surface Redness & Texture, Lip Dryness, plus **Crown Density %**, **Hair Shine %**, **Hairline Symmetry %**, and **Growth Since Haircut** with qualitative traffic-light gauges (`MetricInterpreter`).
- **Private Check-In Photo Storage** — Saved strictly inside app-private `filesDir/checkins` (with `.nomedia`), hidden from the gallery, with optional automatic deletion immediately after metrics are extracted.

### Product Shelf & Offline INCI Conflict Engine (`Shelf` Tab)
- **100% In-App CameraX Everywhere** — Live CameraX EAN/UPC barcode scanning (`OpenBeautyFactsClient`), optional **Groq Vision** product recognition (`qwen/qwen3.8-27b` primary + `meta-models/muse-spark-open` fallback), dedicated 100% offline **In-App CameraX INCI OCR** (`InAppOcrCameraDialog`), on-demand **Web Search (AI)** (`openai/gpt-oss-20b` → `120b` with `browser_search`), and **Share-to-Sera (`ACTION_SEND`)** text import support.
- **Bundled 69-Ingredient INCI Database** — Offline `assets/inci_database.json` covering hydrators, AHAs/BHAs/PHAs, retinoids, Vitamin C, soothing agents, peptides, prescription topicals (`Erythromycin`, `Clindamycin`), scalp actives (`Ketoconazole`, `Caffeine`, `Minoxidil`), and **7 localized active conflict rules**.
- **Unified Routine Shelf** — Organize cleansers, serums, moisturizers, haircare, supplements, and Rx items into morning/evening/hair routine slots with async 256px thumbnail decoding and offline preset quick-add.

### Personal Trends, Floating AI Coach & Botanical Apothecary Design System
- **Personal Rolling Trends (`Trends` Tab)** — 7-day and 30-day rolling personal baselines for skin, **T-Zone Shine**, **4-zone blemish breakdown**, hair metrics, and routine consistency *(informational self-tracking only — never medical diagnoses)*.
- **Context-Aware Top-Bar AI Coach (`AiCoachChatSheet`)** — Accessible from any tab via the top-bar AI button next to Settings (never overlapping lists); reads your opted-in local Routine & Hydration, Shelf & INCI, and Check-In summary (`AppDataContextBuilder`) on demand, and strictly matches your message language (English or Hungarian).
- **4-Card Onboarding, Live Groq Quota Monitor & Protected Key Vault (`Settings`)** — First-launch 4-card swipeable guide (replayable anytime from *Settings → App Guide*) plus a beginner 4-step Groq key setup walkthrough, live `x-ratelimit-*` quota tracking, and an AES-256-GCM encrypted key vault (`gsk_••••••••1234`) with Change & Delete confirmation safeguards.
- **Botanical Apothecary Palette, Plus Jakarta Sans & 120Hz Expressive Motion** — Replaces legacy neon green with **Botanical Apothecary** tokens (`#2D5A4B` Deep Sage / `#F6F5F0` Warm Stone Light, `#6EE7B7` Soft Botanical Sage / `#0A0D0B` Dark / `#000000` AMOLED) via `SelfCareThemeTokens.colors` (`hydration`, `healthy`, `warning`, `heroBorder`, `surfaceQuiet`), bundled offline **Plus Jakarta Sans** (`tnum` tabular numerals), directional shared-axis tab transitions, tactile `0.96x` spring press physics, full system **Reduced Motion** support, unified 24dp vector icons (`AppIcons.kt`, **zero Unicode emojis**), and strict **429/429** EN/HU bilingual string parity.
- **Complete Local SAF JSON Backup & Network Hardening** — Room `v8` with **6 active tables** (`routine_logs`, `products`, `face_check_ins`, `hygiene_logs`, `haircut_baselines`, `water_logs`) + `BackupRepository` (`sera-backup.json`) preserving backward-compatible `v3.x` JSON import via `ignoreUnknownKeys = true`, single shared `OkHttpClient` pool with 2 MB bounded API reads, strict numeric barcode path validation, and `network_security_config.xml` blocking cleartext HTTP on all API levels (26–36).

---

## Privacy & Permissions

Sera is built around **local-first privacy**: **zero ads, zero first-party analytics or crash trackers, zero cloud save**, `android:allowBackup="false"`, and **zero background network calls** (even update checks only run when you tap *Check for Updates*).

### What Stays 100% On-Device
- **Check-in selfies & CV metrics** — Analyzed completely offline via bundled ML Kit + Dual-ONNX Runtime (`YOLOv8s` + `EfficientNet-B0`). Photos are saved only in app-private storage (`filesDir/checkins` with `.nomedia`) and can auto-delete immediately after analysis.
- **Database & Backups** — All **6 active Room `v8` tables** (`routine_logs`, `products`, `face_check_ins`, `hygiene_logs`, `haircut_baselines`, `water_logs`) stay strictly local. Backups use Android's local SAF JSON export/import (`BackupRepository`), with backward compatibility for legacy `v3.x` backup JSONs (`ignoreUnknownKeys = true`).

### Optional, Strictly User-Initiated Network Requests
Nothing is sent unless you explicitly trigger a feature:
- **Public Product Lookups (anonymous GET):** `Open Beauty Facts` and `Wikimedia Commons` when you search or scan a product barcode.
- **GitHub Releases Update Check:** `api.github.com` only when you manually tap *Check for Updates* in Settings.
- **Optional Groq AI (`api.groq.com`, your own `gsk_...` key):** Used only when you trigger *Product Photo AI* (sends that product photo), *Web Search (AI)* (sends your product query), or *AI Coach Chat* (sends your message plus an anonymized plain-text summary of the log categories you opt into — never check-in photos, names, emails, or birth dates). Per Groq's Services Agreement, API inputs are **not used for model training**.
- *SDK note:* Bundled Google ML Kit runs all vision/OCR/barcode models offline without uploading images, though Google Play Services may collect anonymous internal ML Kit SDK diagnostics on devices with Play Services installed.

### Permissions
- `android.permission.CAMERA` — In-app CameraX selfie check-ins, barcode scanning, product recognition, and offline INCI OCR (`InAppOcrCameraDialog`).
- `android.permission.POST_NOTIFICATIONS` — Optional local routine, hydration, shave, and haircut reminders.
- `android.permission.INTERNET` — Only for the user-initiated lookups and optional Groq API calls listed above.
- `android.permission.REQUEST_INSTALL_PACKAGES` — Only when you tap *Install Update* in the in-app release downloader.

---

## Download & Verification

Pre-built APKs are available on the [**Releases**](https://github.com/kicsirigo/SelfCare/releases/tag/v4.0.0) page *(APK size includes the bundled offline ML Kit models + ONNX Runtime with INT8 YOLOv8s & EfficientNet-B0 models for 100% offline face, blemish, T-Zone shine, skin, hair, OCR, and barcode analysis)*:

- **`Sera-release.apk`** — Recommended. Signed, R8-minified, and resource-shrunk release build, verified with fail-closed SHA-256 in the in-app Download Manager.
- **`Sera-debug.apk`** — Unminified debug build for testing and inspection.

### Verify APK Integrity
Download `SHA256SUMS.txt` from the release and verify locally:
```bash
sha256sum -c SHA256SUMS.txt
```

---

## Tech Stack & Architecture

- **Brand & Package:** **Sera** `v4.0.0` (`versionCode = 59`, `applicationId = com.sera.app`, `namespace = com.selfcare.app`)
- **Language & Build:** Kotlin 2.2.21, JVM 21 toolchain, Gradle Version Catalog (`gradle/libs.versions.toml`), KSP
- **UI:** Jetpack Compose + Material 3 Expressive, bundled offline **Plus Jakarta Sans** (`tnum`), **Botanical Apothecary** Light/Dark/AMOLED themes via `SelfCareThemeTokens.colors`, `ExpressiveMotion.kt` (directional tabs, `bounceClick`, Reduced Motion), `AppIcons.kt` 24dp vectors (zero Unicode emojis)
- **Persistence:** Room 2.8.5 (`SelfCareDatabase` v8, `MIGRATION_7_8`, 6 active tables), Jetpack DataStore Preferences
- **Camera & On-Device ML:** 100% In-App CameraX 1.5.3 (`Camera2Interop`), bundled ML Kit (`face-mesh-detection`, `segmentation-selfie`, `text-recognition`, `barcode-scanning`), ONNX Runtime INT8 (`YOLOv8s` + `EfficientNet-B0`) with XNNPACK + CPU fallback (`2..4` threads)
- **Min / Target SDK:** API 26 (Android 8.0) / API 36 (Android 16)

```text
app/src/main/java/com/selfcare/app/
├── MainActivity.kt                          # Edge-to-edge host, 4-tab Expressive dock, top-bar AI Coach & SAF backup
├── SelfCareApp.kt                           # Application entry point & replaceable test container
├── di/AppContainer.kt                       # Manual DI container for repos, ML/ONNX scanners, remote clients & CV
├── data/
│   ├── local/
│   │   ├── SelfCareDatabase.kt              # Room database (v8, 6 active tables, MIGRATION_7_8)
│   │   ├── SettingsRepository.kt            # DataStore preferences (theme, locale, water target, routine order, Groq quota)
│   │   ├── SecretKeyCipher.kt               # Android Keystore AES-GCM encryption for local API key
│   │   ├── dao/                             # RoutineDao, ProductDao, FaceCheckInDao, HygieneDao, HaircutBaselineDao, HydrationDao
│   │   └── entity/                          # RoutineLogEntity, ProductEntity, FaceCheckInEntity, HygieneLogEntity, HaircutBaselineEntity, WaterLogEntity
│   ├── ml/                                  # MlKitFaceAnalyzer, MlKitOcrScanner, MlKitBarcodeScanner, OnnxAcneDetector, OnnxSkinSignalsAnalyzer, TaskAwait
│   ├── preset/PresetProductCatalog.kt       # Offline Rx, skincare, hair & supplement presets
│   ├── remote/                              # GroqVisionProductClient, OpenBeautyFactsClient, RemoteLookupModels, AppUpdateManager
│   └── repository/                          # RoutineRepository, HygieneRepository, HydrationRepository, ProductRepository, FaceCheckInRepository, BackupRepository
├── domain/
│   ├── ai/AppDataContextBuilder.kt          # Structured local summary builder for AI Coach
│   ├── cv/                                  # ImageNormalizer, FaceMetricCalculator, LightingQualityChecker, HaircutTracker, MetricInterpreter, SkinSignalsHybridFusion, YoloBlemishPostProcessor
│   ├── health/StreakCalculator.kt           # Routine adherence & streak calculator
│   ├── inci/                                # InciDatabaseLoader, InciParser, InciConflictDetector, InciEngine, InciModels, SharedProductTextParser
│   └── ml/                                  # FaceAnalyzer (LiveFaceGuidance), OcrScanner, BarcodeScanner interfaces
├── notifications/                           # NotificationHelper, ReminderReceiver, ReminderScheduler
└── ui/
    ├── components/                          # ExpressiveMotion, MetricGaugeComponents, CelebrationAnimations
    ├── icons/AppIcons.kt                    # Centralized 24dp monochrome vector icons
    ├── localization/LocaleHelper.kt         # In-app Auto / EN / HU locale helper (429/429 keys)
    ├── onboarding/                          # OnboardingDialog (4-card guide) & GroqSetupGuideDialog
    ├── theme/                               # Plus Jakarta Sans Type.kt, Color.kt, Theme.kt (SelfCareThemeTokens)
    ├── routine/                             # RoutineScreen (Today Hub & Hydration Pulse) & RoutineViewModel
    ├── checkin/                             # CheckInScreen & CheckInViewModel
    ├── shelf/                               # ShelfScreen, ShelfViewModel, InAppOcrCameraDialog, ProductLiveScannerView & SmartScanQueryExtractor
    ├── trends/                              # TrendsScreen & TrendsViewModel
    ├── coach/                               # AiCoachChatSheet & AiCoachViewModel
    └── settings/                            # SettingsScreen, SettingsViewModel & PatchNotesDialog
```

---

## Building from Source

### Prerequisites
- **JDK 21**
- **Android SDK** with Build-Tools & Platform API 36

### Setup & Commands
```bash
# Clone the repository
git clone https://github.com/kicsirigo/SelfCare.git
cd SelfCare

# Configure local environment (git-ignored)
cp .env.example .env

# Compile debug Kotlin sources
./gradlew :app:compileDebugKotlin

# Run all 93 unit & Robolectric E2E tests
./gradlew :app:testDebugUnitTest

# Run fast unit tests only
./gradlew :app:testDebugUnitTest --tests "com.selfcare.app.unit.*"

# Build Debug APK
./gradlew :app:assembleDebug
```

---

## Testing

The test suite includes **93 automated tests** across **23 test suites** (`app/src/test/java/com/selfcare/app/`):
- **Unit Suites (18 suites, 74 tests):**
  - `RoutineRepositoryTest`, `BackupRepositoryTest`, `Migration7To8Test` (1-tap completion, skip/reorder persistence, midnight rollover, Room `MIGRATION_7_8`, 6-table SAF JSON roundtrip & `v3.x` legacy import compatibility)
  - `GroqVisionProductClientTest`, `OpenBeautyFactsTest`, `InciEngineTest`, `SmartScanTest`, `SharedProductTextParserTest`, `PresetCatalogAndMetricInterpreterTest`, `ProductAdviceAndCategoryTest` (Groq Vision & `gpt-oss` Web Search JSON/reasoning parsing, language detection, 69-INCI conflicts, barcode & OCR extraction, `tZoneShineScore` & category checks)
  - `ImageNormalizerTest`, `FaceMetricCalculatorTest`, `LightingQualityTest`, `HaircutTrackerTest`, `FaceCheckInRepositoryTest`, `SkinSignalsHybridFusionTest`, `BlemishAndUpdateManagerTest`, `YoloBlemishAndPatchNotesTest` (damped Gray-World WB, Laplacian sharpness, specular glare masking & `computeTZoneShineScore`, 4-zone blemish mapping, Dual-ONNX post-processing & fusion, stubble Sobel score, fail-closed SHA-256 `Sera-release.apk` update verification)
- **Robolectric + Compose UI E2E Suites (5 suites, 19 tests, injecting deterministic ML fakes):**
  - `Tier1FeatureCoverageTest` — Core 4-tab routine, OBF + OCR + INCI, face check-in (T-Zone shine & 4-zone blemishes), and haircut flows
  - `Tier2BoundaryCornerTest` — Empty states, missing camera permission, poor lighting warning, offline API fallback, midnight rollover, duplicate logs, auto-delete verification
  - `Tier3PersistenceAndLocalizationTest` — Room 6-entity persistence, SAF JSON roundtrip, privacy/`.gitignore`/manifest checks, `com.sera.app` / `4.0.0` verification, **429/429** EN/HU parity, and zero-emoji enforcement
  - `Tier4UserJourneyTest` — Full cross-screen skincare → Routine Today Pulse `+250 ml` hydration → check-in → personal trends journey
  - `ReadmeScreenshotGeneratorTest` — Deterministic Compose + Skia native renderer generating the 4 `docs/screenshots/v400_real_*.png` showcase screenshots

---

## Credits

**made by: kicsirigo**
