# Electricity Bill Reader

Upload a PNG of an electricity bill, get a summary, and ask questions about it.
The bill is read by an AI model chosen in `application.properties`: Claude (Anthropic Java SDK) or any
OpenAI-compatible API (OpenAI, Azure OpenAI, Ollama, Groq, OpenRouter, ...).

```
Electricity-Bill-review/
├── ElectricityBillReader/   Spring Boot 4 backend           (http://localhost:8080)
│   ├── pom.xml
│   └── src/
└── frontend/                React + Vite + TypeScript UI    (http://localhost:5173)
```

Paths and commands below are relative to the `Electricity-Bill-review/` root folder.

## Run

### 1. Backend

Choose the AI provider in `ElectricityBillReader/src/main/resources/application.properties`:

```properties
ai.provider=anthropic        # or: openai
ai.anthropic.model=claude-opus-5-5
ai.openai.model=gpt-4o
ai.openai.base-url=https://api.openai.com/v1   # e.g. http://localhost:11434/v1 for Ollama
```

Then set the API key for that provider:

```bash
# anthropic: ANTHROPIC_API_KEY, or `ant auth login`
$env:ANTHROPIC_API_KEY="sk-ant-..."
# openai-compatible:
$env:OPENAI_API_KEY="sk-..."
```

Any `ai.*` property can also be overridden at startup, e.g. `--ai.provider=openai`.

Then run `ElectricityBillReaderApplication` from IntelliJ, or:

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

## API

| Method | Path | Body | Response |
|---|---|---|---|
| `POST` | `/api/bills` | multipart `file` (PNG, also JPEG/WEBP, max 5 MB) | `{ billId, fileName, summary, extracted }` |
| `GET` | `/api/bills/export.csv` | none | CSV: `file_name,bill_json`, one row per uploaded bill |
| `POST` | `/api/bills/{billId}/questions` | `{ "question": "..." }` | `{ question, answer }` |
| `DELETE` | `/api/bills/{billId}` | none | `204` |

Errors return `{ "error": "..." }`.

## Notes

- **What is read:** billing period, meter readings, units consumed, charges, taxes and payable amounts.
  **Personal information is not extracted:** names, addresses, CNICs, phone numbers and
  account/consumer/reference numbers are left out of the summary, and follow-up questions asking
  for them are declined (see the prompts in `BillService`).
- Bills and conversations are kept **in memory**. They are lost when the backend restarts.
- `extracted` holds non-identifying data only: billing period and dates, tariff, meter readings,
  units, itemised charges, taxes, adjustments and amounts payable. Names, addresses, account /
  consumer / meter numbers are excluded. The prompt is in `service/BillExtractor.java`.
- The CSV covers every bill uploaded since the backend started, including bills whose chat was
  closed with "Upload another". The UI links to it from the page header.
- Each question is sent with the bill image and the earlier questions and answers, so follow-up
  questions work. Prompt caching keeps repeat questions cheaper.
- Provider code lives in `ElectricityBillReader/src/main/java/org/example/billreader/ai/`. To add another
  provider, implement `AiProvider` and annotate it with
  `@ConditionalOnProperty(name = "ai.provider", havingValue = "<name>")`.
- Anthropic only: prompt caching, `ai.anthropic.effort`, and server-side refusal fallback
  (`ai.anthropic.fallbacks=true`; if Claude's safety classifier declines a request, the API retries it
  on a fallback model).
