export interface UploadResponse {
  billId: string
  fileName: string
  summary: string
  /** Non-identifying billing details, readings, charges, taxes and amounts payable. */
  extracted: Record<string, unknown>
}

/** level1.csv: bill_id (file name without extension) + extracted JSON, one row per uploaded bill. */
export const EXPORT_CSV_URL = '/api/bills/export.csv'

/** level2.csv: bill_id,question_id,question,answer for every question asked in the chat. */
export const QUESTIONS_CSV_URL = '/api/bills/questions.csv'

export interface AskResponse {
  question: string
  answer: string
}

async function handle<T>(res: Response): Promise<T> {
  if (!res.ok) {
    let message = `Request failed (${res.status})`
    try {
      const body = await res.json()
      if (body?.error) message = body.error
    } catch {
      /* non-JSON error body */
    }
    throw new Error(message)
  }
  return res.json() as Promise<T>
}

export async function uploadBill(file: File): Promise<UploadResponse> {
  const form = new FormData()
  form.append('file', file)
  const res = await fetch('/api/bills', { method: 'POST', body: form })
  return handle<UploadResponse>(res)
}

export async function askQuestion(billId: string, question: string): Promise<AskResponse> {
  const res = await fetch(`/api/bills/${encodeURIComponent(billId)}/questions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ question }),
  })
  return handle<AskResponse>(res)
}

export async function deleteBill(billId: string): Promise<void> {
  await fetch(`/api/bills/${encodeURIComponent(billId)}`, { method: 'DELETE' })
}
