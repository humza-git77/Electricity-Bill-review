import { useEffect, useRef, useState } from 'react'
import type { DragEvent, FormEvent } from 'react'
import Markdown from 'react-markdown'
import { EXPORT_CSV_URL, askQuestion, deleteBill, downloadAnswersCsv, uploadBill } from './api'
import type { UploadResponse } from './api'
import './App.css'

interface ChatMessage {
  role: 'user' | 'assistant' | 'error'
  text: string
}

const SUGGESTIONS = [
  'What is the total amount due?',
  'When is the payment due?',
  'How many kWh did I use this period?',
  'Break down the charges for me.',
]

function App() {
  const [file, setFile] = useState<File | null>(null)
  const [previewUrl, setPreviewUrl] = useState<string | null>(null)
  const [bill, setBill] = useState<UploadResponse | null>(null)
  const [uploading, setUploading] = useState(false)
  const [uploadError, setUploadError] = useState<string | null>(null)
  const [dragging, setDragging] = useState(false)

  const [messages, setMessages] = useState<ChatMessage[]>([])
  const [question, setQuestion] = useState('')
  const [asking, setAsking] = useState(false)

  const [answering, setAnswering] = useState(false)
  const [answersError, setAnswersError] = useState<string | null>(null)
  const [questionsFile, setQuestionsFile] = useState<File | null>(null)
  const [questionsDragging, setQuestionsDragging] = useState(false)
  const questionsInput = useRef<HTMLInputElement>(null)

  const fileInput = useRef<HTMLInputElement>(null)
  const chatEnd = useRef<HTMLDivElement>(null)

  useEffect(() => {
    chatEnd.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages, asking])

  useEffect(() => () => {
    if (previewUrl) URL.revokeObjectURL(previewUrl)
  }, [previewUrl])

  function selectFile(f: File | undefined) {
    if (!f) return
    if (f.type !== 'image/png') {
      setUploadError('Please choose a PNG image of your electricity bill.')
      return
    }
    setUploadError(null)
    setFile(f)
    setPreviewUrl(URL.createObjectURL(f))
  }

  function onDrop(e: DragEvent<HTMLDivElement>) {
    e.preventDefault()
    setDragging(false)
    selectFile(e.dataTransfer.files?.[0])
  }

  async function onUpload() {
    if (!file) return
    setUploading(true)
    setUploadError(null)
    try {
      const result = await uploadBill(file)
      setBill(result)
      setMessages([])
    } catch (err) {
      setUploadError((err as Error).message)
    } finally {
      setUploading(false)
    }
  }

  async function send(q: string) {
    const text = q.trim()
    if (!text || !bill || asking) return
    setQuestion('')
    setMessages((m) => [...m, { role: 'user', text }])
    setAsking(true)
    try {
      const res = await askQuestion(bill.billId, text)
      setMessages((m) => [...m, { role: 'assistant', text: res.answer }])
    } catch (err) {
      setMessages((m) => [...m, { role: 'error', text: (err as Error).message }])
    } finally {
      setAsking(false)
    }
  }

  function selectQuestions(f: File | undefined) {
    if (!f) return
    if (!f.name.toLowerCase().endsWith('.csv')) {
      setAnswersError('Please choose a .csv file.')
      return
    }
    setAnswersError(null)
    setQuestionsFile(f)
  }

  async function onDownloadAnswers() {
    if (!questionsFile || answering) return
    setAnswering(true)
    setAnswersError(null)
    try {
      await downloadAnswersCsv(questionsFile)
    } catch (err) {
      setAnswersError((err as Error).message)
    } finally {
      setAnswering(false)
    }
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault()
    send(question)
  }

  function reset() {
    if (bill) deleteBill(bill.billId)
    setBill(null)
    setFile(null)
    setPreviewUrl(null)
    setMessages([])
    setUploadError(null)
    if (fileInput.current) fileInput.current.value = ''
  }

  return (
    <div className="app">
      <header className="app-header">
        <h1>⚡ Electricity Bill Reader</h1>
        <p>Upload a PNG of your electricity bill and ask questions about it.</p>
        <a className="download-link" href={EXPORT_CSV_URL} download>
          ⬇ Download CSV of all uploaded bills
        </a>
      </header>

      <section className="card questions-card">
        <div className="questions-text">
          <h2>Answer a questions CSV</h2>
          <p className="muted">
            Upload a CSV with the columns <code>bill_id,question_id,question,answer</code> (e.g. level2.csv).
            Questions are answered for bills you have uploaded, matched by file name
            (<code>IESCO_0002</code> ↔ <code>IESCO_0002.png</code>); other rows are left blank.
          </p>
        </div>
        <div
          className={`questions-drop ${questionsDragging ? 'dragging' : ''}`}
          onClick={() => questionsInput.current?.click()}
          onDragOver={(e) => { e.preventDefault(); setQuestionsDragging(true) }}
          onDragLeave={() => setQuestionsDragging(false)}
          onDrop={(e) => {
            e.preventDefault()
            setQuestionsDragging(false)
            selectQuestions(e.dataTransfer.files?.[0])
          }}
          role="button"
          tabIndex={0}
          onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && questionsInput.current?.click()}
        >
          {questionsFile
            ? <>📄 <strong>{questionsFile.name}</strong> · click to change</>
            : <><strong>Click to choose</strong> or drag &amp; drop a .csv file</>}
          <input
            ref={questionsInput}
            type="file"
            accept=".csv,text/csv"
            hidden
            onChange={(e) => selectQuestions(e.target.files?.[0])}
          />
        </div>
        <button className="primary" disabled={!questionsFile || answering} onClick={onDownloadAnswers}>
          {answering ? (<><span className="spinner" /> Answering…</>) : '⬇ Answer & download CSV'}
        </button>
        {answersError && <p className="error">{answersError}</p>}
      </section>

      {!bill ? (
        <section className="card upload-card">
          <div
            className={`dropzone ${dragging ? 'dragging' : ''}`}
            onClick={() => fileInput.current?.click()}
            onDragOver={(e) => { e.preventDefault(); setDragging(true) }}
            onDragLeave={() => setDragging(false)}
            onDrop={onDrop}
            role="button"
            tabIndex={0}
            onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && fileInput.current?.click()}
          >
            {previewUrl ? (
              <img src={previewUrl} alt="Bill preview" className="preview" />
            ) : (
              <>
                <div className="dropzone-icon">📄</div>
                <p><strong>Click to choose</strong> or drag &amp; drop a PNG file</p>
                <p className="muted">Max 5 MB</p>
              </>
            )}
            <input
              ref={fileInput}
              type="file"
              accept="image/png"
              hidden
              onChange={(e) => selectFile(e.target.files?.[0])}
            />
          </div>

          {file && <p className="file-name">{file.name} · {(file.size / 1024).toFixed(0)} KB</p>}
          {uploadError && <p className="error">{uploadError}</p>}

          <button className="primary" disabled={!file || uploading} onClick={onUpload}>
            {uploading ? (<><span className="spinner" /> Reading bill…</>) : 'Upload & analyse'}
          </button>
        </section>
      ) : (
        <main className="workspace">
          <aside className="card bill-panel">
            <div className="panel-header">
              <h2>Your bill</h2>
              <button className="link" onClick={reset}>Upload another</button>
            </div>
            {previewUrl && <img src={previewUrl} alt="Uploaded bill" className="bill-image" />}
            <h3>Summary</h3>
            <div className="markdown summary"><Markdown>{bill.summary}</Markdown></div>
            <details className="extracted">
              <summary>Extracted data (JSON)</summary>
              <pre>{JSON.stringify(bill.extracted, null, 2)}</pre>
            </details>
          </aside>

          <section className="card chat-panel">
            <h2>Ask about this bill</h2>
            <div className="messages">
              {messages.length === 0 && (
                <div className="suggestions">
                  <p className="muted">Try one of these:</p>
                  {SUGGESTIONS.map((s) => (
                    <button key={s} className="chip" onClick={() => send(s)} disabled={asking}>{s}</button>
                  ))}
                </div>
              )}
              {messages.map((m, i) => (
                <div key={i} className={`message ${m.role}`}>
                  {m.role === 'assistant' ? <div className="markdown"><Markdown>{m.text}</Markdown></div> : m.text}
                </div>
              ))}
              {asking && <div className="message assistant thinking"><span className="spinner" /> Thinking…</div>}
              <div ref={chatEnd} />
            </div>
            <form className="ask-form" onSubmit={onSubmit}>
              <input
                value={question}
                onChange={(e) => setQuestion(e.target.value)}
                placeholder="e.g. Why is my bill higher than usual?"
                disabled={asking}
              />
              <button className="primary" type="submit" disabled={asking || !question.trim()}>Ask</button>
            </form>
          </section>
        </main>
      )}
    </div>
  )
}

export default App
