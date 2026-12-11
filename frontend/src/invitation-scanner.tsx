import { useEffect, useRef, useState } from 'react'
import { invitationTokenFromScan } from './invitation-code'

type ScanStatus = 'idle' | 'starting' | 'scanning' | 'invalid' | 'unavailable'

export function InvitationScanner({
  onInvitation,
}: {
  onInvitation: (token: string) => void
}) {
  const videoRef = useRef<HTMLVideoElement>(null)
  const stopRef = useRef<(() => void) | null>(null)
  const [status, setStatus] = useState<ScanStatus>('idle')
  const open = status === 'starting' || status === 'scanning' || status === 'invalid'

  useEffect(() => {
    function closeOnExit() {
      if (stopRef.current) {
        stopRef.current()
        setStatus('idle')
      }
    }
    function closeWhenHidden() {
      if (document.hidden) closeOnExit()
    }
    window.addEventListener('pagehide', closeOnExit)
    document.addEventListener('visibilitychange', closeWhenHidden)
    return () => {
      window.removeEventListener('pagehide', closeOnExit)
      document.removeEventListener('visibilitychange', closeWhenHidden)
      stopRef.current?.()
    }
  }, [])

  async function start() {
    const video = videoRef.current
    if (!video || !navigator.mediaDevices?.getUserMedia) {
      setStatus('unavailable')
      return
    }
    let stream: MediaStream | undefined
    let timer: number | undefined
    let stopped = false
    function stop() {
      stopped = true
      window.clearTimeout(timer)
      stream?.getTracks().forEach((track) => track.stop())
      if (video && video.srcObject === stream) video.srcObject = null
      stopRef.current = null
    }
    function fail() {
      stop()
      setStatus('unavailable')
    }
    stopRef.current = stop
    setStatus('starting')
    try {
      stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: { ideal: 'environment' } },
        audio: false,
      })
      if (stopped) {
        stream.getTracks().forEach((track) => track.stop())
        return
      }
      video.srcObject = stream
      await video.play()
      if (stopped) return
      const { default: decode } = await import('jsqr')
      if (stopped) return
      const canvas = document.createElement('canvas')
      const context = canvas.getContext('2d', { willReadFrequently: true })
      if (!context) {
        fail()
        return
      }
      setStatus('scanning')

      function scan() {
        if (stopped || !video || !context) return
        if (!stream?.getVideoTracks().some((track) => track.readyState === 'live')) {
          fail()
          return
        }
        if (
          video.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA &&
          video.videoWidth &&
          video.videoHeight
        ) {
          try {
            const scale = Math.min(1, 640 / Math.max(video.videoWidth, video.videoHeight))
            const width = Math.max(1, Math.round(video.videoWidth * scale))
            const height = Math.max(1, Math.round(video.videoHeight * scale))
            if (canvas.width !== width || canvas.height !== height) {
              canvas.width = width
              canvas.height = height
            }
            context.drawImage(video, 0, 0, width, height)
            const frame = context.getImageData(0, 0, width, height)
            const decoded = decode(frame.data, width, height, {
              inversionAttempts: 'dontInvert',
            })
            if (decoded) {
              const token = invitationTokenFromScan(decoded.data, window.location.origin)
              if (token) {
                stop()
                onInvitation(token)
                return
              }
              setStatus('invalid')
            }
          } catch {
            fail()
            return
          }
        }
        timer = window.setTimeout(scan, 160)
      }
      scan()
    } catch {
      if (!stopped) fail()
    }
  }

  function toggle(button: HTMLButtonElement) {
    if (stopRef.current) {
      stopRef.current()
      setStatus('idle')
      button.focus()
    } else {
      void start()
    }
  }

  return (
    <div>
      <button
        type="button"
        className="primary"
        onClick={(event) => toggle(event.currentTarget)}
      >
        {open ? 'Scan abbrechen' : 'QR-Code scannen'}
      </button>
      <video
        className="qr-preview"
        ref={videoRef}
        muted
        playsInline
        hidden={!open}
        aria-label="Kameravorschau"
      />
      {status === 'starting' && <p role="status">Kamera wird geöffnet …</p>}
      {status === 'scanning' && <p role="status">Halte den Einladungs-QR-Code vor die Kamera.</p>}
      {status === 'invalid' && (
        <p role="status">
          Das ist kein Mia-Kalender-Einladungscode. Scanne den persönlichen QR-Code.
        </p>
      )}
      {status === 'unavailable' && (
        <p role="alert">
          Die Kamera ist nicht verfügbar. Öffne stattdessen deinen persönlichen Einladungslink.
        </p>
      )}
    </div>
  )
}
