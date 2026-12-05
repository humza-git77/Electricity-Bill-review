export interface UploadResponse {
  billId: string
  fileName: string
  summary: string
  /** Non-identifying billing details, readings, charges, taxes and amounts payable. */
  extracted: Record<string, unknown>
}

/** CSV of every uploaded bill (file name + extracted JSON). */
export const EXPORT_CSV_URL = '/api/bills/export.csv'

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

/**
 * Uploads a questions CSV (bill_id,question_id,question,answer, e.g. level2.csv) and downloads it
 * back with answers filled in for every uploaded bill. Bills that were not uploaded keep an empty
 * answer. Throws with the server's message if the CSV is not in that format.
 */
export async function downloadAnswersCsv(questions: File): Promise<void> {
  const form = new FormData()
  form.append('file', questions)
  const res = await fetch('/api/bills/answers.csv', { method: 'POST', body: form })
  if (!res.ok) await handle<never>(res)

  const disposition = res.headers.get('Content-Disposition') ?? ''
  const fileName = /filename="?([^";]+)"?/.exec(disposition)?.[1] ?? questions.name
  const url = URL.createObjectURL(await res.blob())
  const a = document.createElement('a')
  a.href = url
  a.download = fileName
  document.body.appendChild(a)
  a.click()
  a.remove()
  URL.revokeObjectURL(url)
}

export async function deleteBill(billId: string): Promise<void> {
  await fetch(`/api/bills/${encodeURIComponent(billId)}`, { method: 'DELETE' })
}
