import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.tsx'

async function bootstrap() {
  // Opt-in only; do not intercept the normal backend on port 5173.
  if (import.meta.env.DEV && import.meta.env.VITE_ENABLE_MSW === 'true') {
    const { worker } = await import('./mocks/api/browser')
    await worker.start({ onUnhandledRequest: 'bypass' })
  }
  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <App />
    </StrictMode>,
  )
}

void bootstrap().catch((error: unknown) => {
  console.error('Application initialization failed:', error)
  const root = document.getElementById('root')
  if (root) root.textContent = '애플리케이션 초기화에 실패했습니다. 개발자 콘솔을 확인해 주세요.'
})
