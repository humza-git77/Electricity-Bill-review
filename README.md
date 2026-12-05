# Electricity Bill Review
# Video Link to the Demo : https://www.loom.com/share/9fbdea90aa2d459e96a92a2adfc14f17

Upload a picture of an electricity bill, get a plain-language summary, and ask follow-up questions about it.
The bill is read by an AI model chosen in `application.properties`: Claude (Anthropic Java SDK) or any
OpenAI-compatible API (OpenAI, Azure OpenAI, Ollama, Groq, OpenRouter, ...).

```
Electricity-Bill-review/
├── ElectricityBillReader/   Spring Boot 4 backend (Java 21)    http://localhost:8080
│   ├── pom.xml
│   └── src/main/java/org/example/billreader/
│       ├── ai/              AI provider abstraction (Anthropic, OpenAI-compatible)
│       ├── controller/      REST API (/api/bills)
│       ├── service/         Bill extraction, summaries, Q&A sessions
│       └── model/           DTOs
└── frontend/                React 19 + Vite + TypeScript UI    http://localhost:5173
Dockerfile                   Builds both into one image          http://localhost:8080
```

## Technologies used

### Backend (`ElectricityBillReader/`)

| Technology | Version | Used for |
|---|---|---|
| Java | 21 | Language; virtual threads run the summary and JSON extraction calls in parallel |
| Spring Boot (Web MVC) | 4.1 | REST API (`/api/bills`), multipart uploads, serving the built UI in Docker |
| Spring `RestClient` | (Spring Boot) | HTTP calls to OpenAI-compatible APIs |
| Jackson | 3 (`tools.jackson`) | Parsing and writing the extracted bill JSON |
| Anthropic Java SDK | 3.16 | Calling Claude models |
| Maven | 3.9+ | Build and dependency management |
| Spring Boot DevTools | (Spring Boot) | Auto-restart during local development |

### Frontend (`frontend/`)

| Technology | Version | Used for |
|---|---|---|
| React | 19 | User interface |
| TypeScript | 7 | Type-checked UI code |
| Vite | 8 | Dev server (with `/api` proxy to the backend) and production build |
| react-markdown | 10 | Rendering the AI's Markdown summaries and answers |
| oxlint | 1 | Linting |

### Packaging

| Technology | Used for |
|---|---|
| Docker (multi-stage build) | One image: Node 22 builds the UI, Maven + JDK 21 builds the jar, a Java 21 JRE (Alpine) runs it |

### AI usage

The app does not do OCR or parsing itself. Every bill is read by a multimodal (image-capable)
AI model, behind one interface, `AiProvider` (`ai/AiProvider.java`). The `ai.provider` property
picks the implementation:

| Provider | Class | How it connects |
|---|---|---|
| Anthropic Claude (default) | `AnthropicProvider` | Official Anthropic Java SDK, Messages API. Default model `claude-opus-5-5` |
| Any OpenAI-compatible API | `OpenAiCompatibleProvider` | `POST {base-url}/chat/completions` with the image as a base64 data URL. Works with OpenAI, Azure OpenAI, Ollama, Groq, OpenRouter, and others |

**Where the AI is called**

When a bill is uploaded, two AI calls run in parallel on the same image:

1. **Summary** (`BillService`): returns a short Markdown summary with sections for billing period,
   meter readings, units consumed, charges, taxes and duties, and amounts payable.
2. **Structured extraction** (`BillExtractor`): returns one JSON object with a fixed body
   (see [Bills CSV](#bills-csv-level1-format)). The prompt says to use `null` for anything
   missing or unreadable, never to guess. The reply is then cleaned up on the server, so every
   bill has exactly the same keys, in the same order, with the right value types. If the reply
   is not valid JSON, the upload still succeeds and the record gets an `extraction_error` field.
   This JSON is what `GET /api/bills/export.csv` exports.

**Follow-up questions:** each bill has its own chat session (`BillSession`). The first message
holds the bill image, so every question is answered with the bill and the earlier answers in context.

**Guardrails in the prompts**

- Answer only from what is printed on the bill; say plainly when a value is missing.
- Never extract or repeat personal information (names, addresses, CNICs, phone numbers,
  account/consumer/reference numbers, meter serials). Questions asking for these are declined.
- If the image is not an electricity bill, say so.

**Claude-specific features** (used only with `ai.provider=anthropic`)

- **Prompt caching:** the image and conversation are cached, so follow-up questions cost less
  and come back faster.
- **Effort control:** `ai.anthropic.effort` (`low` to `max`) trades answer depth for speed and cost.
- **Refusal handling:** if a safety classifier declines a request, the server can retry it on a
  fallback model (`ai.anthropic.fallbacks`). Refusals from either provider reach the user as clear errors.

**Error handling:** failed provider calls are mapped to authentication, rate-limit, refusal or
other errors (`AiProviderException`), so the UI can show a useful message.

There are two ways to run the app:

- **[With Docker](#option-a-run-with-docker)**: one container serves the UI and the API. Only Docker is needed.
- **[Without Docker](#option-b-run-without-docker-local-development)**: run the backend and frontend separately, with hot reload. Use this for development.

## Option A: Run with Docker

### Prerequisites

- Docker (Docker Desktop on Windows/macOS)
- An API key for the AI provider you choose

### Build and run

From the `Electricity-Bill-review/` root folder:

```bash
docker build -t electricity-bill-review .
```

Run with Claude (Anthropic):

```bash
docker run --rm -p 8080:8080 -e ANTHROPIC_API_KEY=sk-ant-... electricity-bill-review
```

Or with an OpenAI-compatible API:

```bash
docker run --rm -p 8080:8080 \
  -e AI_PROVIDER=openai \
  -e OPENAI_API_KEY=sk-... \
  -e AI_OPENAI_MODEL=gpt-4o \
  electricity-bill-review
```

Open http://localhost:8080.

### How the image works

The `Dockerfile` has three stages:

1. **frontend**: `npm ci && npm run build` produces the static UI in `frontend/dist`.
2. **backend**: the UI is copied into the backend's `static/` resources and `mvn package` builds one Spring Boot jar.
3. **runtime**: a small Java 21 JRE image runs the jar as a non-root user on port 8080.

The UI and `/api` are served from the same origin, so no proxy or CORS setup is needed.

### Configuration in Docker

- API keys are passed with `-e` at run time. They are never stored in the image.
- Any property from `application.properties` can be set as an environment variable: uppercase it
  and replace `.` and `-` with `_`. For example `ai.provider` → `AI_PROVIDER`,
  `ai.anthropic.model` → `AI_ANTHROPIC_MODEL`, `ai.max-tokens` → `AI_MAX_TOKENS`.
- To keep keys out of your shell history, put them in a `.env` file (already git-ignored and
  docker-ignored) and run `docker run --rm -p 8080:8080 --env-file .env electricity-bill-review`.
- JVM options can be passed with `-e JAVA_OPTS="-Xmx512m"`.
- To reach a model running on your machine (e.g. Ollama) from the container, use
  `-e AI_OPENAI_BASE_URL=http://host.docker.internal:11434/v1`.

## Option B: Run without Docker (local development)

### Prerequisites

- Java 21+
- Maven 3.9+ (or run from IntelliJ IDEA)
- Node.js 20.19+ (or 22.12+) and npm
- An API key for the AI provider you choose

### 1. Backend

Choose the AI provider in `ElectricityBillReader/src/main/resources/application.properties`:

```properties
ai.provider=anthropic        # or: openai
ai.anthropic.model=claude-opus-5-5
ai.openai.model=gpt-4o
ai.openai.base-url=https://api.openai.com/v1   # e.g. http://localhost:11434/v1 for Ollama
```

The model must support image input. Set the API key for that provider as an environment variable
(do not put keys in `application.properties`):

```powershell
# Anthropic: ANTHROPIC_API_KEY, or `ant auth login`
$env:ANTHROPIC_API_KEY="sk-ant-..."
# OpenAI-compatible:
$env:OPENAI_API_KEY="sk-..."
```

Any `ai.*` property can also be overridden at startup, e.g. `--ai.provider=openai`.

Run `ElectricityBillReaderApplication` from IntelliJ, or:

```bash
cd ElectricityBillReader
mvn spring-boot:run
```

### 2. Frontend

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173. The Vite dev server proxies `/api` to the backend on port 8080.

Other scripts: `npm run build` (production build to `frontend/dist`), `npm run lint`, `npm run preview`.

## API

| Method | Path | Body | Response |
|---|---|---|---|
| `POST` | `/api/bills` | multipart `file` (PNG, also JPEG/WEBP, max 5 MB) | `{ billId, fileName, summary, extracted }` |
| `GET` | `/api/bills/export.csv` | none | `level1.csv`: `bill_id,json`, one row per uploaded bill (see below) |
| `GET` | `/api/bills/questions.csv` | none | `level2.csv`: `bill_id,question_id,question,answer`, one row per question asked (see below) |
| `POST` | `/api/bills/{billId}/questions` | `{ "question": "..." }` | `{ question, answer }` |
| `DELETE` | `/api/bills/{billId}` | none | `204` |

Errors return `{ "error": "..." }`.

### Bills CSV (level1 format)

The **Download level1.csv (uploaded bills)** link calls `GET /api/bills/export.csv` and downloads `level1.csv`
with the columns `bill_id,json`:

- `bill_id` is the uploaded file name without its extension (`IESCO_0002.png` → `IESCO_0002`).
  If a file was uploaded more than once, only its latest upload is included.
- `json` is the extracted bill, always with this body (`null` when a value is not on the bill):

```json
{
  "provider": "KE | LESCO | IESCO",
  "tariff": "string",
  "sanctioned_load_kw": "number",
  "bill_month": "YYYY-MM",
  "reading_date": "YYYY-MM-DD",
  "issue_date": "YYYY-MM-DD",
  "due_date": "YYYY-MM-DD",
  "previous_reading": "number",
  "current_reading": "number",
  "units_consumed": "number",
  "charges": [
    { "type": "energy | fixed | fpa | quarterly_adjustment | surcharge | meter_rent | subsidy | other",
      "amount": "number" }
  ],
  "total_charges": "number",
  "taxes": [
    { "type": "gst | electricity_duty | income_tax | municipal_tax | other_tax", "amount": "number" }
  ],
  "total_taxes": "number",
  "current_bill": "number",
  "arrears": "number",
  "payable_within_due_date": "number",
  "payable_after_due_date": "number"
}
```

- `provider` is `KE` for K-Electric / KESC bills, and `null` for companies not in the list.
- Dates that are not in the formats above become `null`.
- Charge types outside the list become `other`, and tax types outside the list become `other_tax`.
  Taxes and duties are listed under `taxes`, not `charges`. Credits and subsidies are negative amounts.
- Totals and payable amounts are taken as printed on the bill, not calculated.

### Asked questions CSV (level2 format)

Every question you ask in the chat about an uploaded bill is recorded with the AI's answer. The
**Download level2.csv (asked questions)** link calls `GET /api/bills/questions.csv` and downloads
them all in one `level2.csv` with the columns `bill_id,question_id,question,answer`:

- `bill_id` is the uploaded file name without its extension (`IESCO_0002.png` → `IESCO_0002`).
  Only uploaded bills that you asked about are included.
- `question_id` is `Q1`, `Q2`, ... for each bill, in the order the questions were asked.
- `answer` is the AI's answer as shown in the chat. It may contain Markdown and line breaks, which
  are quoted in the CSV.
- Questions stay in the file after you click **Upload another**. If the same file is uploaded again,
  its new questions are added under the same `bill_id`.
- Asking the same question again about the same bill keeps one row, with the latest answer. Case and
  extra spaces are ignored when comparing questions.
- Questions that failed (for example a rate-limit error) are not recorded.

## Configuration

| Property | Default | Description |
|---|---|---|
| `ai.provider` | `anthropic` | `anthropic` or `openai` (any OpenAI-compatible API) |
| `ai.max-tokens` | `16000` | Max output tokens per request |
| `ai.anthropic.model` | `claude-opus-5-5` | Claude model ID |
| `ai.anthropic.api-key` | `${ANTHROPIC_API_KEY}` | Blank = use the environment / `ant auth login` profile |
| `ai.anthropic.effort` | `medium` | `low` \| `medium` \| `high` \| `xhigh` \| `max` |
| `ai.anthropic.fallbacks` | `true` | Retry safety-classifier refusals on a fallback model |
| `ai.openai.model` | `gpt-4o` | Model name for the OpenAI-compatible API |
| `ai.openai.api-key` | `${OPENAI_API_KEY}` | API key |
| `ai.openai.base-url` | `https://api.openai.com/v1` | Base URL (Ollama, OpenRouter, Azure, ...) |

## Privacy and data

- **What is read:** billing period, meter readings, units consumed, charges, taxes and payable amounts.
- **Personal information is not extracted:** names, addresses, CNICs, phone numbers and
  account/consumer/reference numbers are left out of the summary, and questions asking for them
  are declined (see the prompts in `BillService` and `BillExtractor`).
- Bills, conversations and asked questions are kept **in memory only** and are lost when the backend restarts.
- The CSV export covers every bill uploaded since the backend started.

## Extending

Provider code lives in `ElectricityBillReader/src/main/java/org/example/billreader/ai/`. To add another
provider, implement `AiProvider` and annotate it with
`@ConditionalOnProperty(name = "ai.provider", havingValue = "<name>")`.

Anthropic-only features: prompt caching, `ai.anthropic.effort`, and server-side refusal fallback.
