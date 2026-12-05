# Electricity Bill Review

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
```

## Prerequisites

- Java 21+
- Maven 3.9+ (or run from IntelliJ IDEA)
- Node.js 20+ and npm
- An API key for the AI provider you choose

## Getting started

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
| `GET` | `/api/bills/export.csv` | none | CSV: `file_name,bill_json`, one row per uploaded bill |
| `POST` | `/api/bills/{billId}/questions` | `{ "question": "..." }` | `{ question, answer }` |
| `DELETE` | `/api/bills/{billId}` | none | `204` |

Errors return `{ "error": "..." }`.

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
- Bills and conversations are kept **in memory only** and are lost when the backend restarts.
- The CSV export covers every bill uploaded since the backend started.

## Extending

Provider code lives in `ElectricityBillReader/src/main/java/org/example/billreader/ai/`. To add another
provider, implement `AiProvider` and annotate it with
`@ConditionalOnProperty(name = "ai.provider", havingValue = "<name>")`.

Anthropic-only features: prompt caching, `ai.anthropic.effort`, and server-side refusal fallback.
