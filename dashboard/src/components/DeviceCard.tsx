import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { Power, Smartphone, Battery, BatteryCharging, Wifi, WifiOff, Radio, MapPin, Bell, BellOff, ChevronRight, Lock, AlertTriangle, Camera, Phone, Shield, Edit3, Save, X, Tv, QrCode, CheckCircle2, Zap, MessageSquare, Navigation, Copy, Check, Trash2, ShieldAlert, EyeOff } from 'lucide-react';
import { Device } from '../types';
import { devicesApi, commandsApi } from '../services/api';

interface DeviceCardProps {
  device: Device;
  onLocate: (deviceId: string) => void;
  onRing: (deviceId: string) => void;
  onStopRing: (deviceId: string) => void;
  onToggleLostMode: (deviceId: string, currentLostMode: boolean) => void;
  onSecureDevice?: (deviceId: string, message: string, callbackPhone: string) => void;
  onEmergencyLockdown?: (deviceId: string) => void;
  onFakeShutdown?: (deviceId: string, enable: boolean) => void;
  onWipeDevice?: (deviceId: string) => void;
  onSync?: (deviceId: string) => void;
  onTakeSelfie?: (deviceId: string) => void;
  onOpenLiveCamera?: (device: Device) => void;
  onOpenScreenMirror?: (device: Device) => void;
  onOpenVoiceCall?: (device: Device) => void;
  onOpenTts?: (device: Device) => void;
  onOpenPoliceReport?: (device: Device) => void;
  onOpenPairing?: (device: Device) => void;
}

export const DeviceCard: React.FC<DeviceCardProps> = ({ device, onLocate, onRing, onStopRing, onToggleLostMode, onSecureDevice, onEmergencyLockdown, onFakeShutdown, onWipeDevice, onSync, onTakeSelfie, onOpenLiveCamera, onOpenScreenMirror, onOpenVoiceCall, onOpenTts, onOpenPoliceReport, onOpenPairing }) => {
  const isOnline = device.status === 'ONLINE';

  // Edit Modal State
  const [isEditing, setIsEditing] = useState(false);
  const [editName, setEditName] = useState(device.device_name || '');
  const [editModel, setEditModel] = useState(device.device_model || '');
  const [editSimNumber, setEditSimNumber] = useState(device.sim_number || '');
  const [isSaving, setIsSaving] = useState(false);
  const [isWakingUp, setIsWakingUp] = useState(false);
  const [copiedSms, setCopiedSms] = useState(false);
  const [copiedCoords, setCopiedCoords] = useState(false);
  const [wakeupMsg, setWakeupMsg] = useState<string | null>(null);
  const [showSecureModal, setShowSecureModal] = useState(false);
  const [secureMessage, setSecureMessage] = useState(device.lost_mode_message || 'This device is lost. Please call the owner immediately.');
  const [securePhone, setSecurePhone] = useState(device.sim_number || '');
  const [showWipeModal, setShowWipeModal] = useState(false);
  const [wipeConfirm, setWipeConfirm] = useState('');
  const [isStealthOff, setIsStealthOff] = useState(false);

  const parseUtc = (dtStr?: string | null) => {
    if (!dtStr) return Infinity;
    const clean = dtStr.endsWith('Z') || dtStr.includes('+') ? dtStr : dtStr + 'Z';
    const parsed = new Date(clean).getTime();
    return isNaN(parsed) ? Infinity : Date.now() - parsed;
  };

  const lastSyncMs = parseUtc(device.last_heartbeat || device.last_sync_time);
  const minutesSinceSync = Math.round(lastSyncMs / 60000);
  const offlineTimeStr = minutesSinceSync > 1440
    ? `${Math.round(minutesSinceSync / 1440)}d ago`
    : minutesSinceSync > 60
    ? `${Math.round(minutesSinceSync / 60)}h ago`
    : minutesSinceSync > 0
    ? `${minutesSinceSync}m ago`
    : 'Just now';

  const getOfflineReason = () => {
    if (device.battery_pct !== null && device.battery_pct !== undefined && device.battery_pct <= 10) {
      return {
        title: `Battery Critical / Depleted (${Math.round(device.battery_pct)}%)`,
        description: `Handset reported low battery (${Math.round(device.battery_pct)}%) before disconnecting. The phone likely shut down or Android power saver killed background radios.`,
        steps: [
          'Connect the phone to a charger and power it on.',
          'Once power is restored, AuraFind will automatically reconnect.'
        ]
      };
    }

    if (!device.wifi_status && (device.network_type === 'NONE' || device.network_type === 'UNKNOWN' || !device.network_type)) {
      return {
        title: 'Network Disconnected (No Wi-Fi / Mobile Data)',
        description: 'The phone lost connection to Wi-Fi and Cellular data, or Airplane mode was enabled.',
        steps: [
          'Verify Wi-Fi or Mobile Data is turned ON on the phone.',
          'Ensure Airplane mode is turned OFF.',
          device.sim_number ? 'Send the SMS Wakeup command to force GPS tracking via cellular SMS.' : 'Insert an active SIM card for SMS tracking backup.'
        ]
      };
    }

    return {
      title: 'Android Doze Mode / Background Sleep',
      description: `Android battery optimizer put the background tracking service to sleep while the phone was idle (${offlineTimeStr}).`,
      steps: [
        'Click "Send Wakeup Ping" below to dispatch an urgent wake command.',
        'On the phone: Open AuraFind -> Tap "Keep Online 24/7" (or Android Settings -> Apps -> AuraFind -> Battery -> choose "Unrestricted").',
        'Enable "Autostart" in your phone\'s security/app manager settings.'
      ]
    };
  };

  const offlineReason = getOfflineReason();

  const handleWakeupDevice = async (id: string) => {
    setIsWakingUp(true);
    try {
      await commandsApi.dispatch(id, 'LOCATE_NOW');
      await commandsApi.dispatch(id, 'HIGH_ACCURACY_MODE');
      setWakeupMsg('Wakeup signal sent! Device will sync when signal reaches handset.');
      setTimeout(() => setWakeupMsg(null), 4000);
      if (onSync) onSync(id);
    } catch (e) {
      setWakeupMsg('Failed to send wakeup command');
      setTimeout(() => setWakeupMsg(null), 4000);
    } finally {
      setIsWakingUp(false);
    }
  };

  const handleSaveEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSaving(true);
    try {
      await devicesApi.update(device.id, {
        device_name: editName,
        device_model: editModel,
        sim_number: editSimNumber,
      });
      device.device_name = editName;
      device.device_model = editModel;
      device.sim_number = editSimNumber;
      setIsEditing(false);
      if (onSync) onSync(device.id);
    } catch (err: any) {
      alert(`Failed to save changes: ${err?.response?.data?.detail || err.message}`);
    } finally {
      setIsSaving(false);
    }
  };

  return (
    <div className={`bg-slate-800/80 border rounded-2xl p-5 transition-all shadow-xl backdrop-blur relative ${
      device.is_lost_mode ? 'border-rose-500/80 ring-2 ring-rose-500/20' : 'border-slate-700/60 hover:border-cyan-500/40'
    }`}>
      
      {/* Lost Mode Banner */}
      {device.is_lost_mode && (
        <div className="mb-3 p-2 bg-rose-500/20 border border-rose-500/40 rounded-xl flex items-center justify-between text-xs font-bold text-rose-300">
          <span className="flex items-center space-x-1">
            <Lock className="w-3.5 h-3.5 animate-pulse" />
            <span>LOST MODE ACTIVE</span>
          </span>
          <button
            onClick={() => onToggleLostMode(device.id, true)}
            className="text-[10px] bg-rose-600 hover:bg-rose-500 text-white px-2 py-0.5 rounded font-bold cursor-pointer"
          >
            Unlock
          </button>
        </div>
      )}

      {/* Battery Beacon Banner if battery < 5% */}
      {device.battery_pct <= 5 && (
        <div className="mb-3 p-2 bg-amber-500/20 border border-amber-500/40 rounded-xl flex items-center space-x-1.5 text-xs font-bold text-amber-300">
          <AlertTriangle className="w-4 h-4 text-amber-400 animate-bounce" />
          <span>BATTERY EMERGENCY BEACON (&le; 5%)</span>
        </div>
      )}

      <div className="flex items-start justify-between">
        <div className="flex items-center space-x-3">
          <div className={`p-3 rounded-xl ${isOnline ? 'bg-emerald-500/10 text-emerald-400 border border-emerald-500/30' : 'bg-slate-700/50 text-slate-400'}`}>
            <Smartphone className="w-6 h-6" />
          </div>
          <div>
            <div className="flex items-center space-x-2">
              <h3 className="text-base font-bold text-white tracking-wide">{device.device_name}</h3>
              <button
                onClick={() => {
                  setEditName(device.device_name || '');
                  setEditModel(device.device_model || '');
                  setEditSimNumber(device.sim_number || '');
                  setIsEditing(true);
                }}
                className="p-1 text-slate-400 hover:text-cyan-400 rounded-lg transition-colors cursor-pointer"
                title="Edit Device & SIM Info"
              >
                <Edit3 className="w-3.5 h-3.5" />
              </button>
            </div>
            <p className="text-xs text-slate-400 font-mono">{device.device_model} • Android {device.android_version}</p>
          </div>
        </div>
        
        {/* Power & Operating Status Badge */}
        <div className="flex flex-col items-end gap-1">
          {isOnline ? (
            <span className="inline-flex items-center px-3 py-1 rounded-full text-xs font-black tracking-wide bg-emerald-500/20 text-emerald-300 border border-emerald-500/40 shadow-sm shadow-emerald-500/20">
              <span className="w-2 h-2 rounded-full mr-1.5 bg-emerald-400 animate-pulse"></span>
              ACTIVE & RUNNING
            </span>
          ) : (
            <span className="inline-flex items-center px-3 py-1 rounded-full text-xs font-black tracking-wide bg-rose-500/20 text-rose-300 border border-rose-500/40 shadow-sm shadow-rose-500/20">
              <span className="w-2 h-2 rounded-full mr-1.5 bg-rose-500"></span>
              {device.battery_pct !== null && device.battery_pct <= 10 ? 'SWITCHED OFF (DEAD BATTERY)' : 'SWITCHED OFF / INACTIVE'}
            </span>
          )}
          <div className="flex items-center gap-1.5 text-[10px]">
            {isOnline && (
              device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? (
                <span className="font-bold text-rose-400 bg-rose-950/80 px-2 py-0.5 rounded border border-rose-800">
                  🛑 LOCATION OFF
                </span>
              ) : (
                <span className="font-bold text-cyan-400 bg-cyan-950/60 px-2 py-0.5 rounded border border-cyan-800/40">
                  📍 GPS ACTIVE
                </span>
              )
            )}
            {!isOnline && (
              <span className="font-mono text-slate-400">
                Last seen: {offlineTimeStr}
              </span>
            )}
          </div>
        </div>
      </div>

      {/* Primary Power & Operating State Bar */}
      <div className={`mt-3 p-3 rounded-xl border flex items-center justify-between transition-all ${
        isOnline
          ? 'bg-emerald-950/30 border-emerald-500/40 text-emerald-200'
          : 'bg-rose-950/30 border-rose-500/40 text-rose-200'
      }`}>
        <div className="flex items-center space-x-2.5">
          <div className={`p-2 rounded-lg ${isOnline ? 'bg-emerald-500/20 text-emerald-400' : 'bg-rose-500/20 text-rose-400'}`}>
            <Power className={`w-4 h-4 ${isOnline ? 'animate-pulse text-emerald-400' : 'text-rose-400'}`} />
          </div>
          <div>
            <div className="text-[11px] font-black uppercase tracking-wider flex items-center gap-1.5">
              <span>HANDSET STATE:</span>
              <span className={`px-2 py-0.5 rounded text-[10px] font-black ${
                isOnline
                  ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/40'
                  : 'bg-rose-500/20 text-rose-300 border border-rose-500/40'
              }`}>
                {isOnline ? '🟢 ACTIVE & POWERED ON' : '🔴 SWITCHED OFF / OFFLINE'}
              </span>
            </div>
            <p className="text-[10px] text-slate-300 mt-0.5">
              {isOnline
                ? 'Handset is powered on, operating system active, and radios transmitting.'
                : (device.battery_pct !== null && device.battery_pct <= 10
                    ? `Handset powered down due to depleted battery (${Math.round(device.battery_pct)}%). Connect charger.`
                    : `Handset is currently switched off, powered down, or in deep airplane/sleep mode.`)}
            </p>
          </div>
        </div>
      </div>

      {/* SIM Phone Number Badge */}
      <div 
        onClick={() => {
          setEditName(device.device_name || '');
          setEditModel(device.device_model || '');
          setEditSimNumber(device.sim_number || '');
          setIsEditing(true);
        }}
        className={`mt-3 px-3 py-2.5 rounded-xl flex items-center justify-between text-xs font-mono transition-all cursor-pointer group ${
          device.sim_number?.includes('SWAPPED')
            ? 'bg-amber-950/60 border border-amber-500/80 hover:bg-amber-900/60 text-amber-200'
            : 'bg-slate-900/90 hover:bg-slate-850 border border-slate-700/70 hover:border-cyan-500/50'
        }`}
        title="Click to view/edit SIM card and phone number"
      >
        <span className="flex items-center space-x-1.5 text-slate-300 group-hover:text-white">
          <Phone className={`w-3.5 h-3.5 ${device.sim_number?.includes('SWAPPED') ? 'text-amber-400 animate-pulse' : 'text-cyan-400'}`} />
          <span className="font-semibold">
            {device.sim_number?.includes('SWAPPED') ? '🚨 SIM SWAPPED / NEW SIM:' : '💳 SIM Card / Carrier:'}
          </span>
        </span>
        <div className="flex items-center space-x-1.5">
          <span className={`font-bold ${
            device.sim_number?.includes('SWAPPED')
              ? 'text-amber-300 font-bold'
              : device.sim_number ? 'text-cyan-300' : 'text-amber-400'
          }`}>
            {device.sim_number || (device.sim_status ? 'Active SIM' : 'No SIM Inserted')}
          </span>
          <Edit3 className="w-3 h-3 text-slate-500 group-hover:text-cyan-400 transition-colors" />
        </div>
      </div>

      {/* Telemetry row */}
      <div className="grid grid-cols-3 gap-2 my-3 bg-slate-900/60 rounded-xl p-3 border border-slate-800 text-xs">
        {/* Battery */}
        <div className="flex items-center space-x-2">
          {device.is_charging ? (
            <BatteryCharging className="w-4 h-4 text-amber-400 animate-pulse" />
          ) : (
            <Battery className={`w-4 h-4 ${device.battery_pct <= 20 ? 'text-rose-400' : 'text-emerald-400'}`} />
          )}
          <div>
            <div className="text-slate-400 text-[10px]">BATTERY</div>
            <div className="font-semibold text-slate-200">{Math.round(device.battery_pct ?? 0)}%</div>
          </div>
        </div>

        {/* Network */}
        <div className="flex items-center space-x-2">
          {device.wifi_status ? (
            <Wifi className="w-4 h-4 text-cyan-400" />
          ) : (
            <WifiOff className="w-4 h-4 text-slate-500" />
          )}
          <div>
            <div className="text-slate-400 text-[10px]">NETWORK</div>
            <div className="font-semibold text-slate-200">{device.network_type || 'OFFLINE'}</div>
          </div>
        </div>

        {/* GPS */}
        <div className="flex items-center space-x-2">
          <Radio className={`w-4 h-4 ${device.gps_status ? 'text-cyan-400' : 'text-slate-500'}`} />
          <div>
            <div className="text-slate-400 text-[10px]">GPS</div>
            <div className="font-semibold text-slate-200">{device.gps_status ? 'ACTIVE' : 'READY'}</div>
          </div>
        </div>
      </div>

      {/* Location Operating & Power Status */}
      <div className="text-xs text-slate-400 space-y-1.5 my-3 bg-slate-900/50 p-2.5 rounded-xl border border-slate-800">
        <div className="flex items-center justify-between">
          <span className="flex items-center gap-1.5 text-slate-300 font-semibold">
            <MapPin className="w-3.5 h-3.5 text-cyan-400" />
            Location Status:
          </span>
          {device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? (
            <span className="font-mono text-rose-400 font-bold bg-rose-950/80 px-2 py-0.5 rounded border border-rose-700/80 text-[11px] flex items-center gap-1">
              <span>🛑</span> SWITCHED OFF (ON MOBILE)
            </span>
          ) : isOnline ? (
            <span className="font-mono text-emerald-400 font-bold bg-emerald-950/80 px-2 py-0.5 rounded border border-emerald-700/80 text-[11px] flex items-center gap-1">
              <span className="w-1.5 h-1.5 rounded-full bg-emerald-400 animate-ping"></span>
              ACTIVE & STREAMING
            </span>
          ) : (
            <span className="font-mono text-slate-400 font-bold bg-slate-800 px-2 py-0.5 rounded text-[11px]">
              INACTIVE (DEVICE SWITCHED OFF)
            </span>
          )}
        </div>

        <div className="flex items-center justify-between pt-1 border-t border-slate-800/60">
          <span className="text-slate-400">GPS Coordinates:</span>
          {device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? (
            <span className="font-mono text-rose-400 font-bold bg-rose-950/60 px-2 py-0.5 rounded border border-rose-800/80">
              🛑 PAUSED ON MOBILE
            </span>
          ) : (
            <span className="font-mono text-slate-300 font-bold">
              {device.last_latitude && device.last_longitude
                ? `${device.last_latitude.toFixed(4)}, ${device.last_longitude.toFixed(4)}`
                : 'Awaiting GPS fix'}
            </span>
          )}
        </div>
        {device.last_latitude && device.last_longitude && device.location_privacy_state !== 'PAUSED_BY_DEVICE_USER' && (
          <div className="flex items-center justify-end gap-2 pt-1">
            <a
              href={`https://www.google.com/maps/dir/?api=1&destination=${device.last_latitude},${device.last_longitude}`}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-cyan-500/15 hover:bg-cyan-500/25 text-cyan-300 border border-cyan-500/30 text-[10px] font-bold transition-colors"
            >
              <Navigation className="w-3 h-3" />
              <span>Directions</span>
            </a>
            <button
              type="button"
              onClick={() => {
                navigator.clipboard.writeText(`${device.last_latitude}, ${device.last_longitude}`);
                setCopiedCoords(true);
                setTimeout(() => setCopiedCoords(false), 2000);
              }}
              className="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-slate-800 hover:bg-slate-700 text-slate-300 border border-slate-700 text-[10px] font-bold transition-colors cursor-pointer"
            >
              {copiedCoords ? <Check className="w-3 h-3 text-emerald-400" /> : <Copy className="w-3 h-3" />}
              <span>{copiedCoords ? 'Copied' : 'Copy Coords'}</span>
            </button>
          </div>
        )}
        <div className="flex items-center justify-between">
          <span>Live Telemetry Sync:</span>
          {isOnline ? (
            <span className="font-mono text-emerald-400 font-bold flex items-center gap-1">
              <span className="w-1.5 h-1.5 rounded-full bg-emerald-400 animate-ping"></span>
              <span>Live Active</span>
            </span>
          ) : (
            <span className="font-mono text-rose-400 font-bold flex items-center gap-1">
              <span className="w-1.5 h-1.5 rounded-full bg-rose-500"></span>
              <span>Offline ({offlineTimeStr})</span>
            </span>
          )}
        </div>
      </div>

      {/* Offline Root-Cause Diagnosis & Fix Guide */}
      {!isOnline && (
        <div className="my-3 bg-amber-950/25 border border-amber-500/30 rounded-xl p-3 space-y-2.5">
          <div className="flex items-start justify-between">
            <div className="flex items-center space-x-2 text-amber-400 font-bold text-xs">
              <AlertTriangle className="w-4 h-4 shrink-0 text-amber-400" />
              <span>Why is this device offline?</span>
            </div>
            <span className="text-[10px] px-2 py-0.5 rounded bg-amber-500/20 text-amber-300 font-mono">
              {offlineTimeStr}
            </span>
          </div>

          {/* Primary Diagnosed Cause */}
          <div className="text-xs text-slate-300 leading-relaxed bg-slate-900/90 p-2.5 rounded-lg border border-slate-800 space-y-1">
            <div className="text-[11px] font-bold text-amber-300 flex items-center gap-1">
              <span>Cause:</span>
              <span className="text-white">{offlineReason.title}</span>
            </div>
            <p className="text-[11px] text-slate-400">{offlineReason.description}</p>
          </div>

          {/* How to Make It Online (Actionable Solutions) */}
          <div className="space-y-1 text-[11px]">
            <div className="font-bold text-cyan-400 flex items-center gap-1">
              <CheckCircle2 className="w-3.5 h-3.5 text-cyan-400 shrink-0" />
              <span>How to make it online:</span>
            </div>
            <ul className="text-slate-300 space-y-1 list-disc list-inside pl-1 text-[11px]">
              {offlineReason.steps.map((step, idx) => (
                <li key={idx}>{step}</li>
              ))}
            </ul>
          </div>

          {/* Action Buttons: 1-Click Wakeup & SMS Wakeup */}
          <div className="pt-1 flex items-center gap-2">
            <button
              onClick={() => handleWakeupDevice(device.id)}
              disabled={isWakingUp}
              className="flex-1 py-1.5 px-3 bg-cyan-600/80 hover:bg-cyan-500 disabled:opacity-50 text-white rounded-lg font-bold text-[11px] flex items-center justify-center gap-1.5 transition-all shadow-md shadow-cyan-600/20 cursor-pointer"
            >
              <Zap className="w-3.5 h-3.5 text-amber-300" />
              <span>{isWakingUp ? 'Sending Wakeup...' : 'Send Wakeup Ping'}</span>
            </button>

            {device.sim_number && (
              <button
                onClick={() => {
                  navigator.clipboard.writeText('#AURAFIND LOCATE');
                  setCopiedSms(true);
                  setTimeout(() => setCopiedSms(false), 2000);
                }}
                className="py-1.5 px-3 bg-purple-900/60 hover:bg-purple-800 border border-purple-600/40 text-purple-200 rounded-lg font-semibold text-[11px] flex items-center justify-center gap-1.5 transition-all cursor-pointer"
                title="Copy emergency SMS to wake up device without internet"
              >
                <MessageSquare className="w-3.5 h-3.5 text-purple-300" />
                <span>{copiedSms ? 'SMS Copied!' : 'SMS Wakeup'}</span>
              </button>
            )}
          </div>

          {wakeupMsg && (
            <div className="text-[10px] text-cyan-300 font-mono bg-cyan-950/60 p-1.5 rounded border border-cyan-800/40 text-center">
              {wakeupMsg}
            </div>
          )}
        </div>
      )}

      {/* Privacy & Consent Status Strip */}
      <div className="my-3 px-3 py-2 bg-slate-900/90 border border-slate-700/80 rounded-xl space-y-1.5">
        <div className="flex items-center justify-between text-[11px] font-bold tracking-wide text-slate-300">
          <span className="flex items-center gap-1">
            <Shield className="w-3.5 h-3.5 text-cyan-400" />
            <span>DEVICE CONSENT & PRIVACY</span>
          </span>
          <span className={`text-[10px] px-1.5 py-0.5 rounded font-bold ${
            device.enrollment_status === 'REVOKED'
              ? 'bg-rose-500/20 text-rose-300 border border-rose-500/30'
              : 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/30'
          }`}>
            {device.enrollment_status || 'ENROLLED'}
          </span>
        </div>
        <div className="grid grid-cols-5 gap-1 pt-1 text-[10px] text-center font-bold font-mono">
          <div className={`p-1 rounded border ${device.camera_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'bg-rose-950/60 border-rose-800/80 text-rose-400' : 'bg-slate-800/80 border-slate-700/60 text-emerald-400'}`} title={device.camera_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'Camera is paused by device user' : 'Camera is allowed'}>
            <div>📷 CAM</div>
            <div className="text-[9px]">{device.camera_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'PAUSED' : 'ACTIVE'}</div>
          </div>
          <div className={`p-1 rounded border ${device.microphone_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'bg-rose-950/60 border-rose-800/80 text-rose-400' : 'bg-slate-800/80 border-slate-700/60 text-emerald-400'}`} title={device.microphone_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'Microphone is paused by device user' : 'Microphone is allowed'}>
            <div>🎙️ MIC</div>
            <div className="text-[9px]">{device.microphone_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'PAUSED' : 'ACTIVE'}</div>
          </div>
          <div className={`p-1 rounded border ${device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'bg-rose-950/60 border-rose-800/80 text-rose-400' : 'bg-slate-800/80 border-slate-700/60 text-emerald-400'}`} title={device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'Location telemetry is paused by device user' : 'Location is allowed'}>
            <div>📍 GPS</div>
            <div className="text-[9px]">{device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'PAUSED' : 'ACTIVE'}</div>
          </div>
          <div className={`p-1 rounded border ${device.speaker_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'bg-rose-950/60 border-rose-800/80 text-rose-400' : 'bg-slate-800/80 border-slate-700/60 text-emerald-400'}`} title={device.speaker_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'Loudspeaker is paused by device user' : 'Speaker is allowed'}>
            <div>🔊 SPK</div>
            <div className="text-[9px]">{device.speaker_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'PAUSED' : 'ACTIVE'}</div>
          </div>
          <div className={`p-1 rounded border ${device.remote_controls_state === 'RESTRICTED' ? 'bg-rose-950/60 border-rose-800/80 text-rose-400' : 'bg-slate-800/80 border-slate-700/60 text-emerald-400'}`} title={device.remote_controls_state === 'RESTRICTED' ? 'Remote controls are restricted by device user' : 'Controls allowed'}>
            <div>🔒 CTRL</div>
            <div className="text-[9px]">{device.remote_controls_state === 'RESTRICTED' ? 'LOCKED' : 'ACTIVE'}</div>
          </div>
        </div>
      </div>

      {/* Google Find My Device Core + Tactical Controls */}
      <div className="grid grid-cols-2 gap-2 pt-2 border-t border-slate-700/60 mb-2">
        <button
          onClick={() => onRing(device.id)}
          className="flex items-center justify-center space-x-1.5 py-2 bg-amber-500/20 hover:bg-amber-500/30 text-amber-300 border border-amber-500/30 rounded-xl text-xs font-bold transition-all cursor-pointer"
          title="Play max-volume alarm for 5 minutes (overrides silent mode)"
        >
          <Bell className="w-4 h-4 text-amber-400 animate-bounce" />
          <span>Play Sound (5m)</span>
        </button>

        <button
          onClick={() => onStopRing(device.id)}
          className="flex items-center justify-center space-x-1.5 py-2 bg-slate-700/50 hover:bg-slate-700 text-slate-300 border border-slate-600/40 rounded-xl text-xs font-bold transition-all cursor-pointer"
        >
          <BellOff className="w-4 h-4 text-slate-400" />
          <span>Stop Sound</span>
        </button>
      </div>

      {/* 1-Click Emergency Theft Lockdown (Beyond Google FMD) */}
      <div className="mb-2">
        <button
          onClick={() => onEmergencyLockdown && onEmergencyLockdown(device.id)}
          className="w-full flex items-center justify-center space-x-1.5 py-2 bg-gradient-to-r from-rose-600/80 to-orange-600/80 hover:from-rose-500 hover:to-orange-500 text-white border border-rose-400/40 rounded-xl text-xs font-black tracking-wide transition-all shadow-lg shadow-rose-900/30 cursor-pointer"
          title="Locks phone, enables High-Accuracy GPS, snaps silent intruder selfie, and syncs telemetry"
        >
          <ShieldAlert className="w-4 h-4" />
          <span>1-Click Emergency Theft Lockdown</span>
        </button>
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
        <button
          onClick={() => {
            if (device.is_lost_mode) {
              onToggleLostMode(device.id, true);
            } else {
              setSecureMessage(device.lost_mode_message || 'This device is lost. Please call the owner immediately.');
              setSecurePhone(device.sim_number || '');
              setShowSecureModal(true);
            }
          }}
          className={`flex items-center justify-center space-x-1 py-1.5 rounded-lg text-xs font-bold transition-all border cursor-pointer ${
            device.is_lost_mode
              ? 'bg-emerald-500/20 border-emerald-500/40 text-emerald-300'
              : 'bg-rose-500/20 border-rose-500/40 text-rose-300 hover:bg-rose-500/30'
          }`}
        >
          <Lock className="w-3.5 h-3.5" />
          <span>{device.is_lost_mode ? 'Unlock Device' : 'Secure Device'}</span>
        </button>

        <button
          onClick={() => onLocate(device.id)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-slate-700/60 hover:bg-slate-700 text-slate-200 border border-slate-600/60 rounded-lg text-xs font-medium transition-colors cursor-pointer"
        >
          <MapPin className="w-3.5 h-3.5 text-cyan-400" />
          <span>Locate Now</span>
        </button>

        <button
          onClick={() => onTakeSelfie && onTakeSelfie(device.id)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-cyan-600/30 hover:bg-cyan-600/40 text-cyan-200 border border-cyan-500/40 rounded-lg text-xs font-bold transition-all cursor-pointer"
        >
          <Camera className="w-3.5 h-3.5 text-cyan-400" />
          <span>Intruder Selfie</span>
        </button>

        <button
          onClick={() => onOpenLiveCamera && onOpenLiveCamera(device)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-rose-600/30 hover:bg-rose-600/40 text-rose-200 border border-rose-500/40 rounded-lg text-xs font-bold transition-all cursor-pointer"
        >
          <Camera className="w-3.5 h-3.5 text-rose-400 animate-pulse" />
          <span>Live Camera</span>
        </button>

        <button
          onClick={() => onOpenScreenMirror && onOpenScreenMirror(device)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-indigo-600/30 hover:bg-indigo-600/40 text-indigo-200 border border-indigo-500/40 rounded-lg text-xs font-bold transition-all shadow cursor-pointer"
        >
          <Tv className="w-3.5 h-3.5 text-indigo-400 animate-pulse" />
          <span>Screen Mirror</span>
        </button>

        <button
          onClick={() => onOpenVoiceCall && onOpenVoiceCall(device)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-emerald-600/30 hover:bg-emerald-600/40 text-emerald-200 border border-emerald-500/40 rounded-lg text-xs font-bold transition-all shadow cursor-pointer"
        >
          <Phone className="w-3.5 h-3.5 text-emerald-400 animate-pulse" />
          <span>Voice Call</span>
        </button>

        <button
          onClick={() => onOpenTts && onOpenTts(device)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-amber-500/20 hover:bg-amber-500/30 text-amber-200 border border-amber-500/40 rounded-lg text-xs font-bold transition-all cursor-pointer"
        >
          <Radio className="w-3.5 h-3.5 text-amber-400" />
          <span>Megaphone</span>
        </button>

        <button
          onClick={() => {
            const next = !isStealthOff;
            setIsStealthOff(next);
            if (onFakeShutdown) onFakeShutdown(device.id, next);
          }}
          className={`flex items-center justify-center space-x-1 py-1.5 rounded-lg text-xs font-bold transition-all border cursor-pointer ${
            isStealthOff
              ? 'bg-emerald-500/20 border-emerald-500/40 text-emerald-300'
              : 'bg-purple-600/25 hover:bg-purple-600/35 border-purple-500/40 text-purple-200'
          }`}
          title="Show fake powered-off black screen while keeping tracking active"
        >
          <EyeOff className="w-3.5 h-3.5" />
          <span>{isStealthOff ? 'Revive Screen' : 'Fake Power-Off'}</span>
        </button>

        <button
          onClick={() => onOpenPairing && onOpenPairing(device)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-cyan-600/20 hover:bg-cyan-600/30 text-cyan-300 border border-cyan-500/30 rounded-lg text-xs font-bold transition-all cursor-pointer"
          title="View Device Pairing QR Code & Credentials"
        >
          <QrCode className="w-3.5 h-3.5 text-cyan-400" />
          <span>Pairing QR</span>
        </button>

        <button
          onClick={() => onOpenPoliceReport && onOpenPoliceReport(device)}
          className="flex items-center justify-center space-x-1 py-1.5 bg-slate-700/80 hover:bg-slate-700 text-slate-200 border border-slate-600/60 rounded-lg text-xs font-bold transition-all cursor-pointer"
        >
          <Shield className="w-3.5 h-3.5 text-cyan-400" />
          <span>Police Dossier</span>
        </button>

        <button
          onClick={() => {
            setWipeConfirm('');
            setShowWipeModal(true);
          }}
          className="flex items-center justify-center space-x-1 py-1.5 bg-rose-950/70 hover:bg-rose-900/80 text-rose-300 border border-rose-700/60 rounded-lg text-xs font-bold transition-all cursor-pointer sm:col-span-2"
          title="Remote Factory Reset / Erase all data on handset"
        >
          <Trash2 className="w-3.5 h-3.5 text-rose-400" />
          <span>Erase Device (Factory Reset)</span>
        </button>
      </div>

      {/* Details Link */}
      <div className="mt-3 text-center">
        <Link
          to={`/devices/${device.id}`}
          className="inline-flex items-center text-xs font-semibold text-cyan-400 hover:text-cyan-300 group"
        >
          <span>Device Health & Settings</span>
          <ChevronRight className="w-3.5 h-3.5 ml-1 group-hover:translate-x-1 transition-transform" />
        </Link>
      </div>

      {/* Secure Device (Lost Mode) Modal */}
      {showSecureModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 backdrop-blur-sm p-4">
          <div className="bg-slate-900 border border-rose-500/40 rounded-2xl max-w-md w-full p-6 shadow-2xl space-y-4">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <div className="flex items-center space-x-2 text-white font-bold">
                <Lock className="w-5 h-5 text-rose-400" />
                <span>Secure Device &amp; Lock Screen</span>
              </div>
              <button type="button" onClick={() => setShowSecureModal(false)} className="text-slate-400 hover:text-white p-1 rounded-lg cursor-pointer">
                <X className="w-5 h-5" />
              </button>
            </div>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                if (onSecureDevice) {
                  onSecureDevice(device.id, secureMessage.trim(), securePhone.trim());
                } else {
                  onToggleLostMode(device.id, false);
                }
                setShowSecureModal(false);
              }}
              className="space-y-3 text-xs"
            >
              <div>
                <label className="block text-slate-400 mb-1 font-semibold">Lock-Screen Recovery Message</label>
                <textarea
                  rows={3}
                  value={secureMessage}
                  onChange={(e) => setSecureMessage(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-white focus:outline-none focus:border-rose-500"
                  placeholder="This phone is lost. Please call the owner."
                  required
                />
              </div>
              <div>
                <label className="block text-slate-400 mb-1 font-semibold">Callback Phone Number (optional)</label>
                <input
                  type="text"
                  value={securePhone}
                  onChange={(e) => setSecurePhone(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-white focus:outline-none focus:border-rose-500 font-mono"
                  placeholder="+91 98765 43210"
                />
              </div>
              <div className="flex items-center justify-end space-x-2 pt-3 border-t border-slate-800">
                <button type="button" onClick={() => setShowSecureModal(false)} className="px-4 py-2 bg-slate-800 hover:bg-slate-700 text-slate-300 rounded-xl font-bold cursor-pointer">
                  Cancel
                </button>
                <button type="submit" className="px-5 py-2 bg-rose-600 hover:bg-rose-500 text-white rounded-xl font-black shadow-lg shadow-rose-600/20 cursor-pointer">
                  Lock &amp; Secure Device
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Remote Erase / Factory Reset Confirmation Modal */}
      {showWipeModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/85 backdrop-blur-sm p-4">
          <div className="bg-slate-900 border border-rose-600/60 rounded-2xl max-w-md w-full p-6 shadow-2xl space-y-4">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <div className="flex items-center space-x-2 text-rose-400 font-bold">
                <Trash2 className="w-5 h-5" />
                <span>Erase Device (Factory Reset)</span>
              </div>
              <button type="button" onClick={() => setShowWipeModal(false)} className="text-slate-400 hover:text-white p-1 rounded-lg cursor-pointer">
                <X className="w-5 h-5" />
              </button>
            </div>
            <p className="text-xs text-slate-300 leading-relaxed">
              This dispatches <span className="font-mono font-bold text-rose-300">WIPE_DEVICE</span> to{' '}
              <span className="font-bold text-white">{device.device_name}</span>. All local data on the device will be permanently erased when executed.
            </p>
            <div>
              <label className="block text-xs text-slate-400 mb-1 font-semibold">
                Type <span className="font-mono text-rose-400">ERASE</span> to confirm
              </label>
              <input
                type="text"
                value={wipeConfirm}
                onChange={(e) => setWipeConfirm(e.target.value)}
                className="w-full bg-slate-950 border border-rose-700/60 rounded-xl px-3 py-2 text-xs text-white font-mono focus:outline-none focus:border-rose-500"
                placeholder="ERASE"
              />
            </div>
            <div className="flex items-center justify-end space-x-2 pt-3 border-t border-slate-800">
              <button type="button" onClick={() => setShowWipeModal(false)} className="px-4 py-2 bg-slate-800 hover:bg-slate-700 text-slate-300 rounded-xl text-xs font-bold cursor-pointer">
                Cancel
              </button>
              <button
                type="button"
                disabled={wipeConfirm.trim().toUpperCase() !== 'ERASE'}
                onClick={() => {
                  if (onWipeDevice) onWipeDevice(device.id);
                  setShowWipeModal(false);
                }}
                className="px-5 py-2 bg-rose-600 hover:bg-rose-500 disabled:opacity-40 text-white rounded-xl text-xs font-black cursor-pointer"
              >
                Confirm Erase
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Edit Device & SIM Info Modal */}
      {isEditing && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 backdrop-blur-sm p-4">
          <div className="bg-slate-900 border border-slate-700 rounded-2xl max-w-md w-full p-6 shadow-2xl space-y-4">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <div className="flex items-center space-x-2 text-white font-bold">
                <Edit3 className="w-5 h-5 text-cyan-400" />
                <span>Edit Device & SIM Info</span>
              </div>
              <button 
                type="button"
                onClick={() => setIsEditing(false)}
                className="text-slate-400 hover:text-white p-1 rounded-lg cursor-pointer"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <form onSubmit={handleSaveEdit} className="space-y-3 text-xs">
              <div>
                <label className="block text-slate-400 mb-1 font-semibold">Device Name</label>
                <input
                  type="text"
                  value={editName}
                  onChange={(e) => setEditName(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-white focus:outline-none focus:border-cyan-500"
                  placeholder="e.g. Realme 13 5G, Motorola Edge 50"
                  required
                />
              </div>

              <div>
                <label className="block text-slate-400 mb-1 font-semibold">Device Model</label>
                <input
                  type="text"
                  value={editModel}
                  onChange={(e) => setEditModel(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-white focus:outline-none focus:border-cyan-500"
                  placeholder="e.g. Realme RMX5070, motorola edge 50 fusion"
                />
              </div>

              <div>
                <label className="block text-slate-400 mb-1 font-semibold">SIM / Mobile Phone Number</label>
                <input
                  type="text"
                  value={editSimNumber}
                  onChange={(e) => setEditSimNumber(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-white focus:outline-none focus:border-cyan-500 font-mono"
                  placeholder="e.g. +91 9392408017 (Jio 5G) or +91 9876543210"
                />
                <p className="text-[10px] text-slate-500 mt-1">
                  This mobile number will be displayed on this card, in Emergency Lost Mode, and in Police FIR recovery dossiers.
                </p>
              </div>

              <div className="flex items-center justify-end space-x-2 pt-3 border-t border-slate-800">
                <button
                  type="button"
                  onClick={() => setIsEditing(false)}
                  className="px-4 py-2 bg-slate-800 hover:bg-slate-700 text-slate-300 rounded-xl font-bold transition-all cursor-pointer"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={isSaving}
                  className="px-5 py-2 bg-cyan-500 hover:bg-cyan-400 text-slate-950 rounded-xl font-black shadow-lg shadow-cyan-500/20 transition-all flex items-center space-x-1.5 cursor-pointer"
                >
                  <Save className="w-3.5 h-3.5" />
                  <span>{isSaving ? 'Saving...' : 'Save Changes'}</span>
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
