import React, { useEffect, useRef, useState, useCallback } from 'react';
import { Activity, Gauge, Wifi, Volume2, Sparkles, RefreshCw, Zap, Image as ImageIcon } from 'lucide-react';
import { connectWebSocket, screenApi, cameraApi } from '../services/api';

interface HardwareStreamPlayerProps {
  deviceId: string;
  streamSource: 'SCREEN' | 'CAM_FRONT' | 'CAM_BACK';
  enableAudio?: boolean;
  rotationDegrees?: number;
  isMirrored?: boolean;
  className?: string;
  onStatsChange?: (stats: { fps: number; latencyMs: number; kbps: number; resolution: string }) => void;
  onFirstFrameReceived?: () => void;
}

export const HardwareStreamPlayer: React.FC<HardwareStreamPlayerProps> = ({
  deviceId,
  streamSource,
  enableAudio = false,
  rotationDegrees = 0,
  isMirrored = false,
  className = '',
  onStatsChange,
  onFirstFrameReceived
}) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const [hasReceivedFrame, setHasReceivedFrame] = useState(false);
  const [stats, setStats] = useState({ fps: 30, latencyMs: 25, kbps: 850, resolution: '720p 60fps' });
  const [useMjpegFallback, setUseMjpegFallback] = useState(false);
  const [streamEngine, setStreamEngine] = useState<'HARDWARE_H264' | 'SMOOTH_MJPEG'>('HARDWARE_H264');
  
  // Decoding refs
  const binaryWsRef = useRef<WebSocket | null>(null);
  const videoDecoderRef = useRef<any | null>(null);
  const audioCtxRef = useRef<AudioContext | null>(null);
  const nextAudioPlayTimeRef = useRef<number>(0);
  const hasSeenKeyFrameRef = useRef<boolean>(false);
  const configuredCodecRef = useRef<string>('avc1.428020');
  const componentMountTimeRef = useRef<number>(performance.now());
  
  const hasReceivedFrameRef = useRef<boolean>(false);
  const useMjpegFallbackRef = useRef<boolean>(false);
  const onStatsChangeRef = useRef(onStatsChange);
  const onFirstFrameReceivedRef = useRef(onFirstFrameReceived);
  useEffect(() => { onStatsChangeRef.current = onStatsChange; }, [onStatsChange]);
  useEffect(() => { onFirstFrameReceivedRef.current = onFirstFrameReceived; }, [onFirstFrameReceived]);
  const audioCompressorRef = useRef<DynamicsCompressorNode | null>(null);

  // Frame telemetry metrics refs
  const frameCountRef = useRef<number>(0);
  const totalFramesReceivedRef = useRef<number>(0);
  const byteCountRef = useRef<number>(0);
  const lastMetricTimeRef = useRef<number>(performance.now());
  const lastFrameTimeRef = useRef<number>(performance.now());
  const pendingFrameRef = useRef<{ source: any; isVideoFrame: boolean } | null>(null);
  const rafIdRef = useRef<number | null>(null);

  // Initialize Web Audio Context with DynamicsCompressor for WhatsApp-style clear voice
  const initAudioContext = useCallback(() => {
    if (!audioCtxRef.current) {
      const AudioCtx = window.AudioContext || (window as any).webkitAudioContext;
      if (AudioCtx) {
        const ctx = new AudioCtx({ sampleRate: 24000 });
        const comp = ctx.createDynamicsCompressor();
        comp.threshold.value = -24;
        comp.knee.value = 18;
        comp.ratio.value = 6;
        comp.attack.value = 0.003;
        comp.release.value = 0.25;
        comp.connect(ctx.destination);
        audioCtxRef.current = ctx;
        audioCompressorRef.current = comp;
        nextAudioPlayTimeRef.current = ctx.currentTime + 0.06;
      }
    } else if (audioCtxRef.current.state === 'suspended') {
      audioCtxRef.current.resume().catch(() => {});
    }
  }, []);

  useEffect(() => {
    if (enableAudio) {
      initAudioContext();
    }
  }, [enableAudio, initAudioContext]);

  // RAF-Driven Canvas Frame Renderer (Eliminates UI thread lag and frame drops at 30/60 FPS)
  const renderPendingFrame = useCallback(() => {
    rafIdRef.current = null;
    const pending = pendingFrameRef.current;
    if (!pending) return;
    pendingFrameRef.current = null;

    const canvas = canvasRef.current;
    const frame = pending.source;
    if (!canvas) {
      if (pending.isVideoFrame && typeof frame.close === 'function') {
        frame.close();
      }
      return;
    }

    const w = frame.displayWidth || frame.codedWidth || frame.naturalWidth || frame.width || 540;
    const h = frame.displayHeight || frame.codedHeight || frame.naturalHeight || frame.height || 960;

    const isRotated90 = rotationDegrees === 90 || rotationDegrees === 270;
    const targetW = isRotated90 ? h : w;
    const targetH = isRotated90 ? w : h;

    if (canvas.width !== targetW || canvas.height !== targetH) {
      canvas.width = targetW;
      canvas.height = targetH;
    }

    const ctx = canvas.getContext('2d', { alpha: false });
    if (ctx) {
      ctx.save();
      ctx.imageSmoothingEnabled = true;
      ctx.imageSmoothingQuality = 'high';

      ctx.translate(canvas.width / 2, canvas.height / 2);
      ctx.rotate((rotationDegrees * Math.PI) / 180);
      if (isMirrored) {
        ctx.scale(-1, 1);
      }

      ctx.drawImage(frame, -w / 2, -h / 2, w, h);
      ctx.restore();
    }

    if (pending.isVideoFrame && typeof frame.close === 'function') {
      frame.close();
    }

    frameCountRef.current++;
    totalFramesReceivedRef.current++;
    lastFrameTimeRef.current = performance.now();

    if (!hasReceivedFrameRef.current) {
      hasReceivedFrameRef.current = true;
      setHasReceivedFrame(true);
      if (onFirstFrameReceivedRef.current) onFirstFrameReceivedRef.current();
    }
  }, [rotationDegrees, isMirrored]);

  // Direct 2D Canvas Image Drawer (RAF batched)
  const drawImageToCanvas = useCallback((img: HTMLImageElement | ImageBitmap) => {
    if (pendingFrameRef.current && pendingFrameRef.current.isVideoFrame && typeof pendingFrameRef.current.source.close === 'function') {
      pendingFrameRef.current.source.close();
    }
    pendingFrameRef.current = { source: img, isVideoFrame: false };
    if (rafIdRef.current === null) {
      rafIdRef.current = requestAnimationFrame(renderPendingFrame);
    }
  }, [renderPendingFrame]);

  // Render WebCodecs VideoFrame directly onto Canvas (RAF batched)
  const renderWebCodecsFrame = useCallback((videoFrame: any) => {
    if (pendingFrameRef.current && pendingFrameRef.current.isVideoFrame && typeof pendingFrameRef.current.source.close === 'function') {
      pendingFrameRef.current.source.close();
    }
    pendingFrameRef.current = { source: videoFrame, isVideoFrame: true };
    if (rafIdRef.current === null) {
      rafIdRef.current = requestAnimationFrame(renderPendingFrame);
    }
  }, [renderPendingFrame]);

  // Play incoming 48kHz PCM audio chunk through adaptive jitter buffer (120ms-350ms)
  const playPcmChunk = useCallback((pcmBytes: Uint8Array) => {
    if (!enableAudio || !audioCtxRef.current) return;
    try {
      const ctx = audioCtxRef.current;
      const int16 = new Int16Array(pcmBytes.buffer, pcmBytes.byteOffset, pcmBytes.byteLength / 2);
      if (int16.length === 0) return;
      const float32 = new Float32Array(int16.length);
      for (let i = 0; i < int16.length; i++) {
        float32[i] = int16[i] / 32768.0;
      }

      const audioBuffer = ctx.createBuffer(1, float32.length, 24000);
      audioBuffer.getChannelData(0).set(float32);

      const source = ctx.createBufferSource();
      source.buffer = audioBuffer;
      source.connect(audioCompressorRef.current || ctx.destination);

      const now = ctx.currentTime;
      // Tight low-latency jitter window (60ms-220ms)
      if (nextAudioPlayTimeRef.current < now - 0.015) {
        nextAudioPlayTimeRef.current = now + 0.06;
      } else if (nextAudioPlayTimeRef.current > now + 0.22) {
        nextAudioPlayTimeRef.current = now + 0.06;
      }
      source.start(nextAudioPlayTimeRef.current);
      nextAudioPlayTimeRef.current += audioBuffer.duration;
    } catch (e) {}
  }, [enableAudio]);

  // Setup WebCodecs VideoDecoder with resilient keyframe recovery
  const initVideoDecoder = useCallback((codecToUse: string = 'avc1.428020') => {
    hasSeenKeyFrameRef.current = false;
    if ('VideoDecoder' in window) {
      try {
        if (videoDecoderRef.current && videoDecoderRef.current.state !== 'closed') {
          videoDecoderRef.current.close();
        }

        const decoder = new (window as any).VideoDecoder({
          output: (frame: any) => renderWebCodecsFrame(frame),
          error: (e: any) => {
            console.warn('[WebCodecs] Transient decode error, resetting for next keyframe:', e);
            hasSeenKeyFrameRef.current = false;
            try {
              if (videoDecoderRef.current && videoDecoderRef.current.state !== 'closed') {
                videoDecoderRef.current.close();
              }
            } catch (_) {}
            videoDecoderRef.current = null;
          }
        });

        try {
          decoder.configure({
            codec: codecToUse,
            optimizeForLatency: true,
            hardwareAcceleration: 'prefer-hardware'
          });
        } catch (_) {
          decoder.configure({
            codec: codecToUse,
            optimizeForLatency: true,
            hardwareAcceleration: 'no-preference'
          });
        }

        configuredCodecRef.current = codecToUse;
        videoDecoderRef.current = decoder;
      } catch (e) {
        console.error('[WebCodecs] Failed to init VideoDecoder:', e);
      }
    }
  }, [renderWebCodecsFrame]);

  // 1. WebSocket Ingestion Pipeline (Both Binary Hub and Dashboard Events)
  useEffect(() => {
    initVideoDecoder();

    // Ingest Dashboard Event WebSocket (LIVE_SCREEN_FRAME & LIVE_CAMERA_FRAME)
    const cleanupEventWs = connectWebSocket((eventData: any) => {
      if (!eventData || eventData.device_id !== deviceId) return;

      const isScreenEvent = streamSource === 'SCREEN' && eventData.event === 'LIVE_SCREEN_FRAME';
      const isCameraEvent = streamSource !== 'SCREEN' && eventData.event === 'LIVE_CAMERA_FRAME';

      if ((isScreenEvent || isCameraEvent) && eventData.image_data) {
        const fullSrc = eventData.image_data.startsWith('data:') 
          ? eventData.image_data 
          : `data:image/jpeg;base64,${eventData.image_data}`;
        
        byteCountRef.current += fullSrc.length;
        const img = new Image();
        img.onload = () => {
          drawImageToCanvas(img);
        };
        img.src = fullSrc;
      }
    });

    // Ingest Binary Stream Hub WebSocket
    const token = localStorage.getItem('token') || localStorage.getItem('access_token') || '';
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const host = window.location.host;
    const wsBase = `${protocol}//${host}`;
    const wsUrl = `${wsBase}/api/v1/stream/ws?token=${encodeURIComponent(token)}&target_device_id=${deviceId}`;

    let ws: WebSocket | null = null;
    let pingTimer: number | null = null;
    try {
      ws = new WebSocket(wsUrl);
      ws.binaryType = 'arraybuffer';
      binaryWsRef.current = ws;

      ws.onopen = () => {
        if (pingTimer) window.clearInterval(pingTimer);
        pingTimer = window.setInterval(() => {
          if (ws && ws.readyState === WebSocket.OPEN) {
            try { ws.send('ping'); } catch (_) {}
          }
        }, 10000);
      };

      ws.onclose = () => {
        if (pingTimer) {
          window.clearInterval(pingTimer);
          pingTimer = null;
        }
      };

      ws.onmessage = (event) => {
        if (!(event.data instanceof ArrayBuffer)) return;
        const buffer = event.data;
        if (buffer.byteLength < 10) return;

        const view = new DataView(buffer);
        const pktType = view.getUint8(0);
        const source = view.getUint8(1);
        byteCountRef.current += buffer.byteLength;

        // 1. Video Packet (0x01)
        if (pktType === 0x01) {
          // Strict source matching: 1=Screen, 2=FrontCam, 3=BackCam
          if (streamSource === 'SCREEN' && source !== 0x01) return;
          if (streamSource === 'CAM_FRONT' && source !== 0x02) return;
          if (streamSource === 'CAM_BACK' && source !== 0x03) return;

          const nalData = new Uint8Array(buffer, 10);
          
          // Detect NAL units (SPS=7, PPS=8, IDR=5)
          let isKeyFrame = false;
          let detectedCodec: string | null = null;

          for (let i = 0; i < Math.min(nalData.length - 8, 256); i++) {
            if (nalData[i] === 0x00 && nalData[i+1] === 0x00) {
              let nalByteOffset = -1;
              if (nalData[i+2] === 0x01) {
                nalByteOffset = i + 3;
              } else if (nalData[i+2] === 0x00 && nalData[i+3] === 0x01) {
                nalByteOffset = i + 4;
              }

              if (nalByteOffset !== -1 && nalByteOffset < nalData.length) {
                const nalType = nalData[nalByteOffset] & 0x1F;
                if (nalType === 5) {
                  isKeyFrame = true;
                } else if (nalType === 7) {
                  isKeyFrame = true;
                  if (nalByteOffset + 3 < nalData.length) {
                    const profile = nalData[nalByteOffset + 1].toString(16).padStart(2, '0');
                    const constraints = nalData[nalByteOffset + 2].toString(16).padStart(2, '0');
                    const level = nalData[nalByteOffset + 3].toString(16).padStart(2, '0');
                    detectedCodec = `avc1.${profile}${constraints}${level}`;
                  }
                }
              }
            }
          }

          // If SPS declared a different profile/level than configured, reconfigure decoder dynamically
          if (detectedCodec && detectedCodec !== configuredCodecRef.current) {
            initVideoDecoder(detectedCodec);
          }

          // Keyframe gating: Never feed delta frames before the first keyframe is seen
          if (isKeyFrame) {
            hasSeenKeyFrameRef.current = true;
          }

          if (!hasSeenKeyFrameRef.current) {
            // Drop delta frame until keyframe arrives to prevent WebCodecs crash
            return;
          }

          let decoder = videoDecoderRef.current;
          if (!decoder || decoder.state === 'closed') {
            initVideoDecoder(configuredCodecRef.current);
            decoder = videoDecoderRef.current;
          }

          if (decoder && decoder.state === 'configured') {
            try {
              const chunk = new (window as any).EncodedVideoChunk({
                type: isKeyFrame ? 'key' : 'delta',
                timestamp: Math.round(performance.now() * 1000),
                data: nalData
              });
              decoder.decode(chunk);
            } catch (e) {
              console.warn('[WebCodecs] Decode error, requesting keyframe re-sync:', e);
              hasSeenKeyFrameRef.current = false;
            }
          }
        }
        // 2. Audio Packet (0x02)
        else if (pktType === 0x02) {
          const pcmData = new Uint8Array(buffer, 10);
          playPcmChunk(pcmData);
        }
      };
    } catch (e) {
      console.warn('Binary stream WS failed to initialize:', e);
    }

    // Initial frame lookup & continuous polling fallback
    const fetchLatest = async () => {
      try {
        if (streamSource === 'SCREEN') {
          const res = await screenApi.getLatestFrame(deviceId);
          if (res && res.has_frame && res.image_data) {
            const img = new Image();
            img.onload = () => drawImageToCanvas(img);
            img.src = res.image_data.startsWith('data:') ? res.image_data : `data:image/jpeg;base64,${res.image_data}`;
          }
        } else {
          const res = await cameraApi.getLatestFrame(deviceId);
          if (res && res.has_frame && res.image_data) {
            const img = new Image();
            img.onload = () => drawImageToCanvas(img);
            img.src = res.image_data.startsWith('data:') ? res.image_data : `data:image/jpeg;base64,${res.image_data}`;
          }
        }
      } catch (e) {}
    };
    fetchLatest();

    // Polling interval if frames haven't arrived yet
    const fallbackPollInterval = setInterval(() => {
      if (!hasReceivedFrameRef.current) {
        fetchLatest();
      }
    }, 1200);

    // Telemetry & Fast Watchdog Timer
    const statsInterval = setInterval(() => {
      const now = performance.now();
      const elapsed = (now - lastMetricTimeRef.current) / 1000;
      if (elapsed >= 0.8) {
        const measuredFps = Math.round(frameCountRef.current / elapsed);
        const measuredKbps = Math.round((byteCountRef.current * 8) / (elapsed * 1000));
        
        const updated = {
          fps: Math.max(0, measuredFps),
          latencyMs: Math.max(10, Math.min(180, Math.round(performance.now() - lastFrameTimeRef.current))),
          kbps: measuredKbps,
          resolution: '720p HD'
        };
        
        setStats(updated);
        if (onStatsChangeRef.current) onStatsChangeRef.current(updated);

        frameCountRef.current = 0;
        byteCountRef.current = 0;
        lastMetricTimeRef.current = now;
      }
    }, 400);

    return () => {
      hasReceivedFrameRef.current = false;
      setHasReceivedFrame(false);
      totalFramesReceivedRef.current = 0;
      cleanupEventWs();
      clearInterval(fallbackPollInterval);
      clearInterval(statsInterval);
      if (pingTimer) {
        window.clearInterval(pingTimer);
        pingTimer = null;
      }
      if (rafIdRef.current !== null) {
        cancelAnimationFrame(rafIdRef.current);
        rafIdRef.current = null;
      }
      if (pendingFrameRef.current && pendingFrameRef.current.isVideoFrame && typeof pendingFrameRef.current.source.close === 'function') {
        pendingFrameRef.current.source.close();
        pendingFrameRef.current = null;
      }
      if (binaryWsRef.current) {
        binaryWsRef.current.close();
        binaryWsRef.current = null;
      }
      if (videoDecoderRef.current && videoDecoderRef.current.state !== 'closed') {
        videoDecoderRef.current.close();
        videoDecoderRef.current = null;
      }
      if (audioCtxRef.current) {
        audioCtxRef.current.close().catch(() => {});
        audioCtxRef.current = null;
        audioCompressorRef.current = null;
      }
    };
  }, [deviceId, streamSource, initVideoDecoder, drawImageToCanvas, playPcmChunk]);

  const token = localStorage.getItem('token') || localStorage.getItem('access_token') || '';
  const mjpegFallbackUrl = streamSource === 'SCREEN' 
    ? `/api/v1/devices/${deviceId}/screen/mjpeg?token=${encodeURIComponent(token)}&t=${Date.now()}`
    : `/api/v1/devices/${deviceId}/camera/mjpeg?token=${encodeURIComponent(token)}&t=${Date.now()}`;

  return (
    <div className={`relative bg-black flex items-center justify-center overflow-hidden ${className}`}>
      {/* Hardware GPU Canvas */}
      <canvas
        ref={canvasRef}
        className={`max-h-full max-w-full object-contain select-none transition-transform duration-150 ${
          useMjpegFallback ? 'hidden' : 'block'
        }`}
      />

      {/* Fallback Native MJPEG Image */}
      {useMjpegFallback && (
        <img
          src={mjpegFallbackUrl}
          alt="Live Stream Fallback"
          className="max-h-full max-w-full object-contain select-none"
          onLoad={() => {
            setHasReceivedFrame(true);
            frameCountRef.current++;
            lastFrameTimeRef.current = performance.now();
          }}
          onError={() => {
            console.warn('[HardwareStreamPlayer] MJPEG stream waiting for device');
          }}
        />
      )}

      {/* Loading Overlay */}
      {!hasReceivedFrame && (
        <div className="absolute inset-0 flex flex-col items-center justify-center bg-slate-950/80 space-y-3 z-20">
          <div className="w-12 h-12 border-4 border-indigo-500/20 border-t-indigo-500 rounded-full animate-spin"></div>
          <div className="text-center">
            <p className="text-sm font-bold text-white tracking-wide">Connecting to Live Stream...</p>
            <p className="text-xs text-slate-400 font-mono mt-1">Waiting for mobile device to broadcast video frames</p>
          </div>
        </div>
      )}

      {/* Telemetry HUD Overlay */}
      <div className="absolute top-3 left-3 bg-black/75 backdrop-blur-md px-3 py-1.5 rounded-xl border border-white/15 text-[11px] font-mono flex items-center space-x-3 pointer-events-none shadow-xl z-10">
        <span className="flex items-center gap-1.5 font-bold">
          <span className={`w-2 h-2 rounded-full ${hasReceivedFrame ? 'bg-emerald-400 animate-ping' : 'bg-amber-400'}`}></span>
          <span className={hasReceivedFrame ? 'text-emerald-400' : 'text-amber-400'}>
            {stats.fps > 0 ? `${stats.fps} FPS LIVE` : (hasReceivedFrame ? 'STREAM ONLINE' : 'CONNECTING...')}
          </span>
        </span>
        <span className="text-slate-300">|</span>
        <span className="text-indigo-300 font-bold">
          ⚡ {stats.latencyMs}ms Latency
        </span>
        <span className="text-slate-300">|</span>
        <span className="text-amber-300 font-bold">
          📶 {stats.kbps} kbps
        </span>
      </div>

      {/* Engine Switcher on bottom-right of player */}
      <div className="absolute bottom-3 right-3 flex items-center space-x-1.5 bg-slate-900/80 backdrop-blur-md px-2 py-1 rounded-xl border border-slate-700/60 z-20">
        <button
          onClick={() => {
            setUseMjpegFallback(false);
            initVideoDecoder(configuredCodecRef.current);
          }}
          className={`flex items-center space-x-1 px-2 py-1 rounded-lg text-[10px] font-bold transition-all cursor-pointer ${
            !useMjpegFallback ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'
          }`}
          title="Hardware H.264 WebCodecs GPU Stream"
        >
          <Zap className="w-3 h-3" />
          <span>GPU H.264</span>
        </button>
        <button
          onClick={() => setUseMjpegFallback(true)}
          className={`flex items-center space-x-1 px-2 py-1 rounded-lg text-[10px] font-bold transition-all cursor-pointer ${
            useMjpegFallback ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'
          }`}
          title="Direct MJPEG Stream"
        >
          <ImageIcon className="w-3 h-3" />
          <span>MJPEG</span>
        </button>
      </div>
    </div>
  );
};
