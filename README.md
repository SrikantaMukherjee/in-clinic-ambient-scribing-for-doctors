# Ambient Prescription — Android App

**AI-powered ambient clinical documentation for Indian multilingual consultations**

---

## Overview

Ambient Prescription is an Android application designed for doctors in India who want a hands-free, real-time transcription and prescription generation system during patient consultations. The app listens to in-room audio, identifies the doctor's voice versus patients, transcribes in any Indian language, translates to medical-grade English, and extracts a fully structured prescription — all on-screen in a 3-panel landscape layout.

---

## Feature Map

| Usecase | Implementation |
|---|---|
| Doctor voice sampling & identification | `SpeakerEnrollmentManager` — energy-band fingerprint + cosine similarity |
| Multilingual transcription (13 Indian languages + code-switching) | Google Cloud Speech-to-Text v2 **Chirp_2** model |
| Original transcript per speaker (Panel 1) | `ConversationAdapter (showOriginal=true)` |
| Medical English translation (Panel 2) | Google Translate API + Gemini refinement |
| Structured prescription extraction (Panel 3) | Gemini 1.5 Pro with structured JSON prompt |
| FHIR R4 export | `FhirBundleMapper` — Composition + MedicationRequest + Condition + Observation + ServiceRequest |
| Offline persistence | Room DB (sessions + turns) |

---

## Architecture

```
┌──────────────────────────────────────────────────────────────────┐
│                        Android App                               │
│                                                                  │
│  ┌─────────────────┐   binds   ┌──────────────────────────────┐  │
│  │ ConversationActivity │◄──────│ AudioRecordingService        │  │
│  │ (3-panel UI)    │           │ (Foreground, Mic capture)    │  │
│  └────────┬────────┘           │  ├─ AudioRecord (16kHz mono) │  │
│           │ observe             │  ├─ SpeakerEnrollmentManager │  │
│  ┌────────▼────────┐           │  └─ SpeechTranscriptionMgr   │  │
│  │ConversationViewModel│        └──────────────────────────────┘  │
│  │  ├─ GoogleTranslationManager│                                  │
│  │  ├─ GeminiMedicalNLP        │                                  │
│  │  └─ SessionRepository       │                                  │
│  └─────────────────────────────┘                                  │
│           │                                                       │
│  ┌────────▼────────────────────┐                                  │
│  │     Room Database           │                                  │
│  │  sessions + turns tables    │                                  │
│  └────────┬────────────────────┘                                  │
│           │                                                       │
│  ┌────────▼────────────────────┐                                  │
│  │  FhirBundleMapper           │                                  │
│  │  → FHIR R4 JSON Bundle      │                                  │
│  └─────────────────────────────┘                                  │
└──────────────────────────────────────────────────────────────────┘
          │                    │                    │
   Google Speech          Google Translate       Gemini 1.5 Pro
   STT v2 Chirp_2         API v2                (NLP + extraction)
```

---

## 3-Panel Screen Layout (Landscape)

```
┌─────────────────────┬──────────────────────┬─────────────────────┐
│ Panel 1             │ Panel 2              │ Panel 3             │
│ ORIGINAL TRANSCRIPT │ MEDICAL ENGLISH      │ PRESCRIPTION        │
├─────────────────────┼──────────────────────┼─────────────────────┤
│ Doctor [HI]         │ Doctor               │ ■ Chief Complaints  │
│ "Kya taklif hai?"   │ "What are your chief │  · Chest pain x2wks │
│                     │  complaints?"        │  · Dyspnoea on      │
│ Patient [TA]        │ Patient              │    exertion         │
│ "Maarbu vali irukku"│ "I have chest pain   ├─────────────────────┤
│                     │  and dyspnea."       │ ■ Findings          │
│ Doctor [EN]         │ Doctor               │  CVS: S1S2 normal   │
│ "How long?"         │ "Duration of         │  RS: Clear          │
│                     │  symptoms?"          ├─────────────────────┤
│                     │                      │ ■ Lab Tests Ordered │
│                     │                      │  · CBC (Routine)    │
│                     │                      │  · ECG (Urgent)     │
│                     │                      ├─────────────────────┤
│                     │                      │ ■ Medicines         │
│                     │                      │  Aspirin 75mg OD    │
│                     │                      │  Atorvastatin 20mg  │
│                     │                      │  HS × 30 days       │
└─────────────────────┴──────────────────────┴─────────────────────┘
```

---

## Multilingual Support

Supported languages (all Indian language codes for STT v2):

| Language | BCP-47 Code |
|---|---|
| English (India) | en-IN |
| Hindi | hi-IN |
| Bengali | bn-IN |
| Telugu | te-IN |
| Marathi | mr-IN |
| Tamil | ta-IN |
| Gujarati | gu-IN |
| Kannada | kn-IN |
| Malayalam | ml-IN |
| Punjabi | pa-IN |
| Odia | or-IN |
| Assamese | as-IN |
| Urdu | ur-IN |

The **Chirp_2** model supports **intra-sentence code-switching**, meaning a single utterance like *"Mujhe 3 din se fever hai and chest pain bhi hai"* (Hindi + English) will be correctly transcribed as a mixed utterance and properly translated.

---

## Speaker Identification

### Enrollment Flow
1. Doctor opens the app for the first time → `VoiceEnrollmentActivity`
2. Doctor speaks for 10 seconds (any content)
3. App computes an energy-band fingerprint (NUM_ENERGY_BANDS=8, mean + variance per band)
4. Fingerprint persisted to SharedPreferences (survives app restarts)

### Live Identification
- Each 2-second audio chunk is fingerprinted and compared to the stored doctor fingerprint via cosine similarity
- Threshold: `0.78` → ≥0.78 = Doctor, <0.78 = Patient
- Cloud-side diarization from STT v2 further distinguishes Patient 1 / Patient 2 / Patient 3 when multiple patients are present (e.g. family member accompanying patient)

### Production Upgrade Path
Replace the lightweight energy fingerprint with:
- **Google Cloud Speaker Diarization** (already enabled in STT config)
- **TFLite SpeakerNet** (on-device, low-latency)
- The `SpeakerEnrollmentManager.identifySpeaker()` interface remains unchanged

---

## FHIR R4 Output

The app generates a complete **FHIR R4 Document Bundle** containing:

| Resource | Content |
|---|---|
| `Composition` | Document header with sections |
| `Patient` | Patient identity (name if captured) |
| `Practitioner` | Doctor identity |
| `Condition` × n | Chief complaints + clinical findings (ICD-10 coded where Gemini maps them) |
| `Observation` × n | Lab results with values, units, reference ranges |
| `ServiceRequest` × n | Lab tests ordered with urgency |
| `MedicationRequest` × n | Medicines with dosage instructions, duration, quantity |

The bundle is shareable as JSON via Android share sheet and stored in Room DB per session.

---

## Project Structure

```
app/src/main/java/com/ambientprescription/
├── AmbientPrescriptionApp.kt          Hilt application
├── audio/
│   └── SpeakerEnrollmentManager.kt   Voice fingerprint + identification
├── data/
│   ├── local/
│   │   ├── AppDatabase.kt
│   │   ├── SessionDao.kt
│   │   ├── TurnDao.kt
│   │   ├── Converters.kt
│   │   └── entities/
│   │       ├── SessionEntity.kt
│   │       └── TurnEntity.kt
│   ├── models/
│   │   ├── ConversationModels.kt      Core data classes
│   │   └── fhir/
│   │       └── FhirBundleMapper.kt    FHIR R4 generator
│   └── repository/
│       └── SessionRepository.kt
├── di/
│   └── AppModule.kt                   Hilt DI module
├── nlp/
│   ├── GeminiMedicalNLP.kt            Gemini translation refinement + prescription extraction
│   ├── GoogleTranslationManager.kt    Google Translate REST client
│   └── SpeechTranscriptionManager.kt Google STT v2 REST client
├── services/
│   └── AudioRecordingService.kt       Foreground mic capture + pipeline orchestration
└── ui/
    ├── activities/
    │   ├── SplashActivity.kt
    │   ├── VoiceEnrollmentActivity.kt
    │   ├── ConversationActivity.kt    Main 3-panel screen
    │   └── SessionHistoryActivity.kt
    ├── adapters/
    │   ├── ConversationAdapter.kt     Panel 1 & 2 adapter
    │   └── PrescriptionAdapter.kt    Panel 3 sectioned adapter
    └── viewmodels/
        ├── ConversationViewModel.kt   Pipeline orchestration
        └── VoiceEnrollmentViewModel.kt
```

---

## Setup Instructions

### 1. Prerequisites
- Android Studio Hedgehog (2023.1.1) or newer
- Android device / emulator with API 26+ (Android 8.0)
- Google Cloud project with the following APIs enabled:
  - **Cloud Speech-to-Text API v2**
  - **Cloud Translation API**
  - **Generative Language API (Gemini)**

### 2. API Keys
Create or edit `local.properties` in the project root (never commit this file):
```properties
GOOGLE_CLOUD_API_KEY=your_google_cloud_api_key_here
GEMINI_API_KEY=your_gemini_api_key_here
```

### 3. Update Project ID in SpeechTranscriptionManager
In `SpeechTranscriptionManager.kt`, replace:
```kotlin
private const val BASE_URL = "https://speech.googleapis.com/v2/projects/YOUR_PROJECT_ID/..."
```
with your actual Google Cloud Project ID.

### 4. Build & Run
```bash
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

---

## First Run Flow
```
Launch → SplashActivity
    ↓ (first run, no enrollment)
VoiceEnrollmentActivity
    ↓ Doctor speaks 10 seconds
    ↓ Fingerprint saved
ConversationActivity (landscape)
    ↓ Foreground service starts
    ↓ Doctor & patient speak
Panel 1: Original text appears per speaker, with language badge
Panel 2: Medical English translation appears alongside
    ↓ Doctor taps "Stop Recording"
    ↓ Doctor taps "Extract Rx"
Panel 3: Structured prescription populates
    ↓ Doctor taps "FHIR" or "PDF" to export
```

---

## Key Design Decisions

**Why 2-second audio chunks?**
STT accuracy increases with longer context, but 2 seconds gives a good balance between perceived latency and word-error-rate. The 200ms overlap prevents utterance clipping at chunk boundaries.

**Why REST instead of gRPC for STT?**
gRPC requires additional native libraries that significantly increase APK size. For non-streaming (chunk-based) requests, REST via Retrofit is simpler and sufficient. Swap to the gRPC SDK for true real-time streaming if sub-500ms latency is required.

**Why Gemini for prescription extraction instead of a rule-based parser?**
Medical conversations are deeply unstructured and language-mixed. A rule-based parser would require maintaining large language-specific rule sets. Gemini 1.5 Pro's 1M token context window and instruction-following capability handles the full conversation transcript in one call.

**Why the energy-band fingerprint for speaker ID?**
It is entirely on-device, requires no cloud call, and runs in <5ms on modern hardware. It is designed to be replaced by a proper speaker embedding model (TFLite SpeakerNet or Google Cloud Speaker Diarization) when production accuracy is needed.

---

## Roadmap / Production Hardening

- [ ] Replace energy fingerprint with TFLite SpeakerNet embedding
- [ ] Switch STT to gRPC streaming for true real-time output
- [ ] Add Google Cloud AutoML Glossary with Indian drug formulary
- [ ] PDF prescription generation with clinic letterhead (iText)
- [ ] Session history screen with search + FHIR export per session
- [ ] Bluetooth/USB microphone support for better audio quality
- [ ] Offline mode with Vosk on-device STT fallback
- [ ] ICD-10 / SNOMED CT code lookup via Gemini for Condition resources
- [ ] Doctor profile management (name, registration number, clinic)
- [ ] EMR/HIS integration via FHIR REST endpoint push

---

## License

This project is provided as a reference implementation. Ensure compliance with applicable medical device regulations (CDSCO guidelines for software as a medical device) before clinical deployment.
