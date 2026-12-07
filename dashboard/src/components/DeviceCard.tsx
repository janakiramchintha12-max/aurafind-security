import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import {
  Smartphone, Battery, BatteryCharging, Wifi, WifiOff, Radio, MapPin, Bell, BellOff,
  ChevronRight, Lock, AlertTriangle, Camera, Phone, Shield, Edit3, Save, X, Tv,
  QrCode, CheckCircle2, Zap, MessageSquare, Navigation, Copy, Check, Trash2,
  ShieldAlert, EyeOff, Mic, Volume2
} from 'lucide-react';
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

type CardTab = 'RECOVERY' | 'MEDIA' | 'PRIVACY' | 'DIAGNOSTICS';

export const DeviceCard: React.FC<DeviceCardProps> = ({
  device,
  onLocate,
  onRing,
  onStopRing,
  onToggleLostMode,
  onSecureDevice,
  onEmergencyLockdown,
  onFakeShutdown,
  onWipeDevice,
  onSync,
  onTakeSelfie,
  onOpenLiveCamera,
  onOpenScreenMirror,
  onOpenVoiceCall,
  onOpenTts,
  onOpenPoliceReport,
  onOpenPairing,
}) => {
  const isOnline = device.status === 'ONLINE';
  const [activeTab, setActiveTab] = useState<CardTab>('RECOVERY');

  // Edit Modal State
  const [isEditing, setIsEditing] = useState(false);
  const [editName, setEditName] = useState(device.device_name || '');
  const [editModel, setEditModel] = useState(device.device_model || '');
  const [editSimNumber, setEditSimNumber] = useState(device.sim_number || '');
  const [isSaving, setIsSaving] = useState(false);

  // Interactive Action States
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
  const lastSeenLabel = minutesSinceSync > 1440
    ? `${Math.round(minutesSinceSync / 1440)}d ago`
    : minutesSinceSync > 60
    ? `${Math.round(minutesSinceSync / 60)}h ago`
    : minutesSinceSync > 0
    ? `${minutesSinceSync}m ago`
    : 'Just now';

  const getOfflineReason = () => {
    if (device.battery_pct !== null && device.battery_pct !== undefined && device.battery_pct <= 10) {
      return {
        title: `Battery depleted (${Math.round(device.battery_pct)}%)`,
        description: 'The phone likely powered off due to low battery.',
        steps: ['Connect the phone to a charger and power it on to reconnect automatically.'],
      };
    }
    if (!device.wifi_status && (device.network_type === 'NONE' || device.network_type === 'UNKNOWN' || !device.network_type)) {
      return {
        title: 'No network connection',
        description: 'Wi-Fi and mobile data are disconnected, or Airplane Mode is active.',
        steps: [
          'Ensure Wi-Fi or Mobile Data is enabled.',
          device.sim_number ? 'Use SMS Wakeup below to trigger location over cellular SMS.' : 'Add a SIM number to enable SMS fallback.',
        ],
      };
    }
    return {
      title: 'Background sleep / Doze mode',
      description: `Android battery optimization paused background sync (${lastSeenLabel}).`,
      steps: [
        'Send a Wakeup Ping below.',
        'On the phone, set AuraFind Battery usage to Unrestricted.',
      ],
    };
  };

  const offlineReason = getOfflineReason();

  const handleWakeupDevice = async (id: string) => {
    setIsWakingUp(true);
    try {
      await commandsApi.dispatch(id, 'ENABLE_SYSTEM_LOCATION');
      await commandsApi.dispatch(id, 'LOCATE_NOW');
      await commandsApi.dispatch(id, 'HIGH_ACCURACY_MODE');
      setWakeupMsg('Wakeup signal queued — device will sync as soon as reachable.');
      setTimeout(() => setWakeupMsg(null), 4000);
      if (onSync) onSync(id);
    } catch {
      setWakeupMsg('Failed to dispatch wakeup signal');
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

  const consentItems = [
    { label: 'Camera', icon: Camera, paused: device.camera_privacy_state === 'PAUSED_BY_DEVICE_USER' },
    { label: 'Mic', icon: Mic, paused: device.microphone_privacy_state === 'PAUSED_BY_DEVICE_USER' },
    { label: 'GPS', icon: MapPin, paused: device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' },
    { label: 'Speaker', icon: Volume2, paused: device.speaker_privacy_state === 'PAUSED_BY_DEVICE_USER' },
    { label: 'Controls', icon: Lock, paused: device.remote_controls_state === 'RESTRICTED' },
  ];

  return (
    <div
      className={`bg-slate-900/90 border rounded-2xl p-5 transition-all shadow-xl flex flex-col justify-between ${
        device.is_lost_mode
          ? 'border-rose-500/80 ring-2 ring-rose-500/20'
          : 'border-slate-800 hover:border-cyan-500/40'
      }`}
    >
      <div>
        {/* Lost Mode Active Alert */}
        {device.is_lost_mode && (
          <div className="mb-3 px-3 py-2 bg-rose-500/15 border border-rose-500/40 rounded-xl flex items-center justify-between text-xs font-semibold text-rose-300">
            <span className="flex items-center space-x-1.5">
              <Lock className="w-3.5 h-3.5" />
              <span>Lost Mode Active</span>
            </span>
            <button
              onClick={() => onToggleLostMode(device.id, true)}
              className="text-[11px] bg-rose-600 hover:bg-rose-500 text-white px-2.5 py-0.5 rounded-lg font-semibold cursor-pointer"
            >
              Unlock
            </button>
          </div>
        )}

        {/* Low Battery Alert */}
        {device.battery_pct !== null && device.battery_pct !== undefined && device.battery_pct <= 10 && (
          <div className="mb-3 px-3 py-1.5 bg-amber-500/15 border border-amber-500/40 rounded-xl flex items-center space-x-2 text-xs font-medium text-amber-300">
            <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
            <span>Low battery ({Math.round(device.battery_pct)}%)</span>
          </div>
        )}

        {/* Device Header */}
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center space-x-3 min-w-0">
            <div
              className={`p-2.5 rounded-xl border shrink-0 ${
                isOnline
                  ? 'bg-emerald-500/10 text-emerald-400 border-emerald-500/30'
                  : 'bg-slate-800 text-slate-400 border-slate-700'
              }`}
            >
              <Smartphone className="w-5 h-5" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center space-x-1.5">
                <h3 className="text-base font-bold text-white truncate">{device.device_name}</h3>
                <button
                  onClick={() => {
                    setEditName(device.device_name || '');
                    setEditModel(device.device_model || '');
                    setEditSimNumber(device.sim_number || '');
                    setIsEditing(true);
                  }}
                  className="p-1 text-slate-400 hover:text-cyan-400 rounded-lg transition-colors cursor-pointer shrink-0"
                  title="Edit Device & SIM Info"
                >
                  <Edit3 className="w-3.5 h-3.5" />
                </button>
              </div>
              <p className="text-xs text-slate-400 truncate">
                {device.device_model} · Android {device.android_version}
              </p>
            </div>
          </div>

          <div className="flex flex-col items-end shrink-0">
            <span
              className={`inline-flex items-center px-2.5 py-1 rounded-full text-[11px] font-semibold border ${
                isOnline
                  ? 'bg-emerald-500/15 text-emerald-300 border-emerald-500/30'
                  : 'bg-slate-800 text-slate-300 border-slate-700'
              }`}
            >
              <span className={`w-1.5 h-1.5 rounded-full mr-1.5 ${isOnline ? 'bg-emerald-400 animate-pulse' : 'bg-rose-500'}`} />
              {isOnline ? 'Online' : 'Offline'}
            </span>
            <span className="text-[10px] text-slate-500 mt-1">{isOnline ? 'Live sync' : lastSeenLabel}</span>
          </div>
        </div>

        {/* Compact Telemetry Strip */}
        <div className="grid grid-cols-4 gap-2 my-3.5 bg-slate-950/70 rounded-xl p-2.5 border border-slate-800/80 text-xs">
          <div className="flex items-center space-x-1.5">
            {device.is_charging ? (
              <BatteryCharging className="w-4 h-4 text-amber-400 shrink-0" />
            ) : (
              <Battery className={`w-4 h-4 shrink-0 ${device.battery_pct <= 20 ? 'text-rose-400' : 'text-emerald-400'}`} />
            )}
            <div className="min-w-0">
              <div className="text-[10px] text-slate-500">Battery</div>
              <div className="font-semibold text-slate-200">{Math.round(device.battery_pct ?? 0)}%</div>
            </div>
          </div>

          <div className="flex items-center space-x-1.5">
            {device.wifi_status ? (
              <Wifi className="w-4 h-4 text-cyan-400 shrink-0" />
            ) : (
              <WifiOff className="w-4 h-4 text-slate-500 shrink-0" />
            )}
            <div className="min-w-0">
              <div className="text-[10px] text-slate-500">Network</div>
              <div className="font-semibold text-slate-200 truncate">{device.network_type || 'Offline'}</div>
            </div>
          </div>

          <div className="flex items-center space-x-1.5">
            <Radio className={`w-4 h-4 shrink-0 ${device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'text-rose-400' : device.gps_status ? 'text-emerald-400' : 'text-slate-500'}`} />
            <div className="min-w-0">
              <div className="text-[10px] text-slate-500">GPS</div>
              <div className="font-semibold text-slate-200">
                {device.location_privacy_state === 'PAUSED_BY_DEVICE_USER' ? 'Paused' : device.gps_status ? 'Active' : 'Ready'}
              </div>
            </div>
          </div>

          <button
            type="button"
            onClick={() => {
              setEditName(device.device_name || '');
              setEditModel(device.device_model || '');
              setEditSimNumber(device.sim_number || '');
              setIsEditing(true);
            }}
            className="flex items-center space-x-1.5 text-left hover:bg-slate-900 rounded-lg p-0.5 transition-colors cursor-pointer min-w-0"
            title="View or edit SIM number"
          >
            <Phone className={`w-4 h-4 shrink-0 ${device.sim_number?.includes('SWAPPED') ? 'text-amber-400' : 'text-cyan-400'}`} />
            <div className="min-w-0">
              <div className="text-[10px] text-slate-500">SIM</div>
              <div className="font-semibold text-slate-200 truncate">
                {device.sim_number ? device.sim_number : device.sim_status ? 'Active' : 'None'}
              </div>
            </div>
          </button>
        </div>

        {/* Location Quick-Bar */}
        <div className="bg-slate-950/60 border border-slate-800/80 rounded-xl p-3 mb-3.5 space-y-2">
          <div className="flex items-center justify-between text-xs">
            <span className="flex items-center space-x-1.5 text-slate-300 font-medium">
              <MapPin className="w-3.5 h-3.5 text-cyan-400" />
              <span>
                {device.location_privacy_state === 'PAUSED_BY_DEVICE_USER'
                  ? 'Location paused on phone'
                  : device.last_latitude && device.last_longitude
                  ? `${device.last_latitude.toFixed(4)}, ${device.last_longitude.toFixed(4)}`
                  : 'Waiting for GPS fix'}
              </span>
            </span>

            <button
              type="button"
              onClick={() => onLocate(device.id)}
              className="px-2.5 py-1 bg-cyan-600/20 hover:bg-cyan-600/35 text-cyan-300 border border-cyan-500/30 rounded-lg text-[11px] font-semibold transition-colors cursor-pointer"
            >
              Locate Now
            </button>
          </div>

          {device.last_latitude && device.last_longitude && device.location_privacy_state !== 'PAUSED_BY_DEVICE_USER' && (
            <div className="flex items-center gap-2 pt-1 border-t border-slate-800/70">
              <a
                href={`https://www.google.com/maps/dir/?api=1&destination=${device.last_latitude},${device.last_longitude}`}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-slate-800 hover:bg-slate-700 text-cyan-300 text-[11px] font-medium transition-colors"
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
                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-300 text-[11px] font-medium transition-colors cursor-pointer"
              >
                {copiedCoords ? <Check className="w-3 h-3 text-emerald-400" /> : <Copy className="w-3 h-3" />}
                <span>{copiedCoords ? 'Copied' : 'Copy Coords'}</span>
              </button>
              <Link
                to="/live"
                className="ml-auto text-[11px] text-cyan-400 hover:text-cyan-300 font-medium"
              >
                Open Map &rarr;
              </Link>
            </div>
          )}
        </div>

        {/* Interactive Tabbed Control Dock */}
        <div className="grid grid-cols-4 bg-slate-950/90 border border-slate-800 rounded-xl p-1 mb-3 text-[11px] font-semibold">
          {([
            ['RECOVERY', 'Recovery'],
            ['MEDIA', 'Live Media'],
            ['PRIVACY', 'Protection'],
            ['DIAGNOSTICS', isOnline ? 'Health' : 'Offline Help'],
          ] as [CardTab, string][]).map(([tabKey, label]) => (
            <button
              key={tabKey}
              type="button"
              onClick={() => setActiveTab(tabKey)}
              className={`py-1.5 rounded-lg transition-all cursor-pointer ${
                activeTab === tabKey
                  ? 'bg-cyan-600 text-white shadow-sm'
                  : 'text-slate-400 hover:text-slate-200'
              }`}
            >
              {label}
            </button>
          ))}
        </div>

        {/* Tab Content */}
        {activeTab === 'RECOVERY' && (
          <div className="space-y-2">
            <div className="grid grid-cols-2 gap-2">
              <button
                onClick={() => onRing(device.id)}
                className="flex items-center justify-center space-x-1.5 py-2 bg-amber-500/15 hover:bg-amber-500/25 text-amber-300 border border-amber-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
                title="Play max-volume alarm for 5 minutes (overrides silent mode)"
              >
                <Bell className="w-3.5 h-3.5" />
                <span>Play Sound (5m)</span>
              </button>
              <button
                onClick={() => onStopRing(device.id)}
                className="flex items-center justify-center space-x-1.5 py-2 bg-slate-800 hover:bg-slate-700 text-slate-300 border border-slate-700 rounded-xl text-xs font-semibold transition-all cursor-pointer"
              >
                <BellOff className="w-3.5 h-3.5" />
                <span>Stop Sound</span>
              </button>
            </div>

            <div className="grid grid-cols-2 gap-2">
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
                className={`flex items-center justify-center space-x-1.5 py-2 rounded-xl text-xs font-semibold transition-all border cursor-pointer ${
                  device.is_lost_mode
                    ? 'bg-emerald-500/15 border-emerald-500/30 text-emerald-300 hover:bg-emerald-500/25'
                    : 'bg-rose-500/15 border-rose-500/30 text-rose-300 hover:bg-rose-500/25'
                }`}
              >
                <Lock className="w-3.5 h-3.5" />
                <span>{device.is_lost_mode ? 'Unlock Device' : 'Secure Device'}</span>
              </button>

              <button
                onClick={() => onTakeSelfie && onTakeSelfie(device.id)}
                className="flex items-center justify-center space-x-1.5 py-2 bg-cyan-500/15 hover:bg-cyan-500/25 text-cyan-300 border border-cyan-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
              >
                <Camera className="w-3.5 h-3.5" />
                <span>Intruder Selfie</span>
              </button>
            </div>

            <button
              onClick={() => onEmergencyLockdown && onEmergencyLockdown(device.id)}
              className="w-full flex items-center justify-center space-x-1.5 py-2 bg-gradient-to-r from-rose-600/80 to-orange-600/80 hover:from-rose-500 hover:to-orange-500 text-white border border-rose-400/40 rounded-xl text-xs font-bold transition-all cursor-pointer"
              title="Locks phone, enables High-Accuracy GPS, snaps silent intruder selfie, and syncs telemetry"
            >
              <ShieldAlert className="w-3.5 h-3.5" />
              <span>1-Click Emergency Theft Lockdown</span>
            </button>
          </div>
        )}

        {activeTab === 'MEDIA' && (
          <div className="grid grid-cols-2 gap-2">
            <button
              onClick={() => onOpenLiveCamera && onOpenLiveCamera(device)}
              className="flex items-center justify-center space-x-1.5 py-2.5 bg-rose-500/15 hover:bg-rose-500/25 text-rose-200 border border-rose-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
            >
              <Camera className="w-3.5 h-3.5 text-rose-400" />
              <span>Live Camera</span>
            </button>
            <button
              onClick={() => onOpenScreenMirror && onOpenScreenMirror(device)}
              className="flex items-center justify-center space-x-1.5 py-2.5 bg-indigo-500/15 hover:bg-indigo-500/25 text-indigo-200 border border-indigo-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
            >
              <Tv className="w-3.5 h-3.5 text-indigo-400" />
              <span>Screen Mirror</span>
            </button>
            <button
              onClick={() => onOpenVoiceCall && onOpenVoiceCall(device)}
              className="flex items-center justify-center space-x-1.5 py-2.5 bg-emerald-500/15 hover:bg-emerald-500/25 text-emerald-200 border border-emerald-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
            >
              <Phone className="w-3.5 h-3.5 text-emerald-400" />
              <span>Voice Call</span>
            </button>
            <button
              onClick={() => onOpenTts && onOpenTts(device)}
              className="flex items-center justify-center space-x-1.5 py-2.5 bg-amber-500/15 hover:bg-amber-500/25 text-amber-200 border border-amber-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
            >
              <Radio className="w-3.5 h-3.5 text-amber-400" />
              <span>Megaphone</span>
            </button>
          </div>
        )}

        {activeTab === 'PRIVACY' && (
          <div className="space-y-2.5">
            <div className="grid grid-cols-5 gap-1.5 text-[10px] text-center font-semibold">
              {consentItems.map((item) => {
                const Icon = item.icon;
                return (
                  <div
                    key={item.label}
                    className={`p-1.5 rounded-lg border flex flex-col items-center space-y-1 ${
                      item.paused
                        ? 'bg-rose-950/60 border-rose-800/80 text-rose-300'
                        : 'bg-slate-950/80 border-slate-800 text-emerald-400'
                    }`}
                  >
                    <Icon className="w-3.5 h-3.5" />
                    <span>{item.label}</span>
                  </div>
                );
              })}
            </div>

            <div className="grid grid-cols-2 gap-2">
              <button
                onClick={() => {
                  const next = !isStealthOff;
                  setIsStealthOff(next);
                  if (onFakeShutdown) onFakeShutdown(device.id, next);
                }}
                className={`flex items-center justify-center space-x-1.5 py-2 rounded-xl text-xs font-semibold border transition-all cursor-pointer ${
                  isStealthOff
                    ? 'bg-emerald-500/15 border-emerald-500/30 text-emerald-300'
                    : 'bg-purple-500/15 hover:bg-purple-500/25 border-purple-500/30 text-purple-200'
                }`}
              >
                <EyeOff className="w-3.5 h-3.5" />
                <span>{isStealthOff ? 'Revive Screen' : 'Fake Power-Off'}</span>
              </button>

              <button
                onClick={() => onOpenPairing && onOpenPairing(device)}
                className="flex items-center justify-center space-x-1.5 py-2 bg-cyan-500/15 hover:bg-cyan-500/25 text-cyan-300 border border-cyan-500/30 rounded-xl text-xs font-semibold transition-all cursor-pointer"
              >
                <QrCode className="w-3.5 h-3.5" />
                <span>Pairing QR</span>
              </button>

              <button
                onClick={() => onOpenPoliceReport && onOpenPoliceReport(device)}
                className="flex items-center justify-center space-x-1.5 py-2 bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 rounded-xl text-xs font-semibold transition-all cursor-pointer"
              >
                <Shield className="w-3.5 h-3.5 text-cyan-400" />
                <span>Police Dossier</span>
              </button>

              <button
                onClick={() => {
                  setWipeConfirm('');
                  setShowWipeModal(true);
                }}
                className="flex items-center justify-center space-x-1.5 py-2 bg-rose-950/70 hover:bg-rose-900/80 text-rose-300 border border-rose-700/60 rounded-xl text-xs font-semibold transition-all cursor-pointer"
              >
                <Trash2 className="w-3.5 h-3.5 text-rose-400" />
                <span>Erase Device</span>
              </button>
            </div>
          </div>
        )}

        {activeTab === 'DIAGNOSTICS' && (
          <div className="bg-slate-950/70 border border-slate-800 rounded-xl p-3 space-y-2.5 text-xs">
            {isOnline ? (
              <div className="flex items-center space-x-2 text-emerald-300 font-medium">
                <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
                <span>Handset is online, enrolled ({device.enrollment_status}), and syncing normally.</span>
              </div>
            ) : (
              <div className="space-y-1.5">
                <div className="font-semibold text-amber-300 flex items-center space-x-1.5">
                  <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
                  <span>{offlineReason.title}</span>
                </div>
                <p className="text-[11px] text-slate-400">{offlineReason.description}</p>
                <ul className="list-disc list-inside text-[11px] text-slate-300 space-y-0.5">
                  {offlineReason.steps.map((s, idx) => (
                    <li key={idx}>{s}</li>
                  ))}
                </ul>
              </div>
            )}

            <div className="flex items-center gap-2 pt-1">
              <button
                onClick={() => handleWakeupDevice(device.id)}
                disabled={isWakingUp}
                className="flex-1 py-1.5 px-3 bg-cyan-600 hover:bg-cyan-500 disabled:opacity-50 text-white rounded-lg font-semibold text-[11px] flex items-center justify-center gap-1.5 cursor-pointer"
              >
                <Zap className="w-3.5 h-3.5" />
                <span>{isWakingUp ? 'Sending...' : 'Send Wakeup Ping'}</span>
              </button>
              {device.sim_number && (
                <button
                  onClick={() => {
                    navigator.clipboard.writeText('#AURAFIND LOCATE');
                    setCopiedSms(true);
                    setTimeout(() => setCopiedSms(false), 2000);
                  }}
                  className="py-1.5 px-3 bg-slate-800 hover:bg-slate-700 border border-slate-700 text-slate-200 rounded-lg font-semibold text-[11px] flex items-center gap-1 cursor-pointer"
                >
                  <MessageSquare className="w-3.5 h-3.5 text-cyan-400" />
                  <span>{copiedSms ? 'Copied!' : 'SMS Wakeup'}</span>
                </button>
              )}
            </div>
            {wakeupMsg && (
              <div className="text-[11px] text-cyan-300 text-center">{wakeupMsg}</div>
            )}
          </div>
        )}
      </div>

      {/* Footer Link */}
      <div className="mt-4 pt-3 border-t border-slate-800/80 flex items-center justify-between text-xs">
        <span className="text-[11px] text-slate-500 font-mono">{device.id.slice(0, 8)}</span>
        <Link
          to={`/devices/${device.id}`}
          className="inline-flex items-center font-semibold text-cyan-400 hover:text-cyan-300 group"
        >
          <span>Full Device Controls</span>
          <ChevronRight className="w-3.5 h-3.5 ml-1 group-hover:translate-x-0.5 transition-transform" />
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
                <button type="submit" className="px-5 py-2 bg-rose-600 hover:bg-rose-500 text-white rounded-xl font-bold shadow-lg shadow-rose-600/20 cursor-pointer">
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
                className="px-5 py-2 bg-rose-600 hover:bg-rose-500 disabled:opacity-40 text-white rounded-xl text-xs font-bold cursor-pointer"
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
                <span>Edit Device &amp; SIM Info</span>
              </div>
              <button type="button" onClick={() => setIsEditing(false)} className="text-slate-400 hover:text-white p-1 rounded-lg cursor-pointer">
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
                  placeholder="e.g. Realme 13 5G"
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
                />
              </div>

              <div>
                <label className="block text-slate-400 mb-1 font-semibold">SIM / Mobile Phone Number</label>
                <input
                  type="text"
                  value={editSimNumber}
                  onChange={(e) => setEditSimNumber(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-700 rounded-xl px-3 py-2 text-white focus:outline-none focus:border-cyan-500 font-mono"
                  placeholder="+91 9876543210"
                />
              </div>

              <div className="flex items-center justify-end space-x-2 pt-3 border-t border-slate-800">
                <button type="button" onClick={() => setIsEditing(false)} className="px-4 py-2 bg-slate-800 hover:bg-slate-700 text-slate-300 rounded-xl font-bold cursor-pointer">
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={isSaving}
                  className="px-5 py-2 bg-cyan-500 hover:bg-cyan-400 text-slate-950 rounded-xl font-bold flex items-center space-x-1.5 cursor-pointer"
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
