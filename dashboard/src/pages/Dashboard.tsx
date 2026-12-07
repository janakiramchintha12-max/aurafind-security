import React, { useState, useEffect } from 'react';
import {
  Plus, RefreshCw, Smartphone, ShieldCheck, Power,
  Download, QrCode, Copy, Check, Search, X, CheckCircle2, AlertCircle
} from 'lucide-react';
import { devicesApi, commandsApi, connectWebSocket } from '../services/api';
import { Device } from '../types';
import { DeviceCard } from '../components/DeviceCard';
import { DeviceEnrollmentModal } from '../components/DeviceEnrollmentModal';
import { LiveCameraStreamModal } from '../components/LiveCameraStreamModal';
import { LiveScreenMirrorModal } from '../components/LiveScreenMirrorModal';
import { VoiceCallModal } from '../components/VoiceCallModal';
import { TtsVoiceModal } from '../components/TtsVoiceModal';
import { PoliceReportModal } from '../components/PoliceReportModal';
import { LiveDiagnosticsPanel } from '../components/LiveDiagnosticsPanel';

export const DashboardPage: React.FC = () => {
  const [devices, setDevices] = useState<Device[]>([]);
  const [loading, setLoading] = useState(true);
  const [enrollmentOpen, setEnrollmentOpen] = useState(false);
  const [enrollmentDevice, setEnrollmentDevice] = useState<Device | null>(null);
  const [activeCameraDevice, setActiveCameraDevice] = useState<Device | null>(null);
  const [activeScreenMirrorDevice, setActiveScreenMirrorDevice] = useState<Device | null>(null);
  const [activeVoiceDevice, setActiveVoiceDevice] = useState<Device | null>(null);
  const [activeTtsDevice, setActiveTtsDevice] = useState<Device | null>(null);
  const [activeReportDevice, setActiveReportDevice] = useState<Device | null>(null);
  const [alertMsg, setAlertMsg] = useState<{ text: string; type: 'info' | 'success' | 'error' } | null>(null);
  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ONLINE' | 'OFFLINE' | 'LOST'>('ALL');

  const host = typeof window !== 'undefined' ? window.location.hostname : 'localhost';
  const defaultBaseUrl = (host === 'localhost' || host === '127.0.0.1')
    ? 'http://192.168.31.94:8080'
    : (typeof window !== 'undefined' ? window.location.origin : 'https://aurafind-security.onrender.com');

  const [qrBaseUrl, setQrBaseUrl] = useState(defaultBaseUrl);
  const [qrTab, setQrTab] = useState<'download' | 'pair'>('download');
  const [copiedUrl, setCopiedUrl] = useState(false);

  const downloadQrUrl = `${qrBaseUrl}/download`;
  const pairPayload = JSON.stringify({ server_url: qrBaseUrl, auto_pair: true });
  const activeQrData = qrTab === 'download' ? downloadQrUrl : pairPayload;
  const qrImageSrc = `https://api.qrserver.com/v1/create-qr-code/?size=240x240&margin=8&data=${encodeURIComponent(activeQrData)}`;

  const handleCopyUrl = () => {
    navigator.clipboard.writeText(downloadQrUrl);
    setCopiedUrl(true);
    setTimeout(() => setCopiedUrl(false), 2000);
  };

  const fetchDevices = async () => {
    try {
      const list = await devicesApi.list();
      setDevices(list);
    } catch (e) {
      console.error('Failed to fetch devices', e);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    fetchDevices();
    const pollInterval = setInterval(() => {
      fetchDevices();
    }, 3000);

    const cleanupWs = connectWebSocket((eventData) => {
      if (eventData.event === 'DEVICE_STATUS_UPDATE' || eventData.event === 'NEW_LOCATION' || eventData.event === 'OFFLINE_LOCATIONS_SYNCED') {
        fetchDevices();
        if (eventData.event === 'OFFLINE_LOCATIONS_SYNCED') {
          setAlertMsg({
            text: `Synced ${eventData.synced_count} offline locations for device ${eventData.device_id}`,
            type: 'success',
          });
        }
      }
    });

    return () => {
      clearInterval(pollInterval);
      cleanupWs();
    };
  }, []);

  const handleLocate = async (id: string) => {
    try {
      await Promise.all([
        commandsApi.dispatch(id, 'ENABLE_SYSTEM_LOCATION'),
        commandsApi.dispatch(id, 'HIGH_ACCURACY_MODE'),
        commandsApi.dispatch(id, 'LOCATE_NOW'),
      ]);
      setAlertMsg({ text: 'Auto-location & high-accuracy GPS fix requested from device.', type: 'info' });
    } catch {
      setAlertMsg({ text: 'Failed to send locate command.', type: 'error' });
    }
  };

  const handleRing = async (id: string) => {
    try {
      await commandsApi.dispatch(id, 'PLAY_ALARM', { duration_seconds: 300, max_volume: true });
      setAlertMsg({ text: 'Max-volume 5-minute alarm started on device.', type: 'info' });
    } catch {
      setAlertMsg({ text: 'Failed to start alarm.', type: 'error' });
    }
  };

  const handleStopRing = async (id: string) => {
    try {
      await commandsApi.dispatch(id, 'STOP_ALARM');
      setAlertMsg({ text: 'Alarm silenced on device.', type: 'success' });
    } catch {
      setAlertMsg({ text: 'Failed to stop alarm.', type: 'error' });
    }
  };

  const handleTakeSelfie = async (id: string) => {
    try {
      await commandsApi.dispatch(id, 'CAPTURE_SNAPSHOT');
      setAlertMsg({ text: 'Silent front-camera snapshot command sent.', type: 'success' });
    } catch {
      setAlertMsg({ text: 'Failed to request snapshot.', type: 'error' });
    }
  };

  const handleToggleLostMode = async (id: string, currentLostState: boolean) => {
    const action = currentLostState ? 'DISABLE_LOST_MODE' : 'ENABLE_LOST_MODE';
    try {
      await commandsApi.dispatch(id, action);
      await devicesApi.update(id, { is_lost_mode: !currentLostState });
      fetchDevices();
      setAlertMsg({
        text: currentLostState ? 'Device unlocked and Lost Mode deactivated.' : 'Lost Mode enabled on device.',
        type: currentLostState ? 'info' : 'error',
      });
    } catch {
      setAlertMsg({ text: 'Failed to update Lost Mode.', type: 'error' });
    }
  };

  const handleSecureDevice = async (id: string, message: string, callbackPhone: string) => {
    try {
      await commandsApi.dispatch(id, 'ENABLE_LOST_MODE', { message, callback_phone: callbackPhone });
      await devicesApi.update(id, {
        is_lost_mode: true,
        lost_mode_message: message,
        ...(callbackPhone ? { sim_number: callbackPhone } : {}),
      });
      fetchDevices();
      setAlertMsg({ text: 'Device locked with custom recovery message & callback number.', type: 'success' });
    } catch {
      setAlertMsg({ text: 'Failed to secure device.', type: 'error' });
    }
  };

  const handleEmergencyLockdown = async (id: string) => {
    try {
      await Promise.all([
        commandsApi.dispatch(id, 'ENABLE_LOST_MODE'),
        commandsApi.dispatch(id, 'HIGH_ACCURACY_MODE'),
        commandsApi.dispatch(id, 'CAPTURE_SNAPSHOT'),
        commandsApi.dispatch(id, 'FORCE_SYNC'),
      ]);
      fetchDevices();
      setAlertMsg({
        text: 'Emergency Theft Lockdown triggered: Lock + High-Accuracy GPS + Intruder Selfie + Sync.',
        type: 'error',
      });
    } catch {
      setAlertMsg({ text: 'Failed to trigger Emergency Theft Lockdown.', type: 'error' });
    }
  };

  const handleFakeShutdown = async (id: string, enable: boolean) => {
    try {
      await commandsApi.dispatch(id, enable ? 'TRIGGER_FAKE_SHUTDOWN' : 'REVIVE_DEVICE');
      setAlertMsg({
        text: enable ? 'Fake Power-Off overlay activated on handset.' : 'Revive screen command sent to handset.',
        type: 'info',
      });
    } catch {
      setAlertMsg({ text: 'Failed to toggle Fake Power-Off.', type: 'error' });
    }
  };

  const handleWipeDevice = async (id: string) => {
    try {
      await commandsApi.dispatch(id, 'WIPE_DEVICE', { confirm: 'ERASE' });
      setAlertMsg({ text: 'Remote Erase command dispatched to device.', type: 'error' });
    } catch {
      setAlertMsg({ text: 'Failed to dispatch Remote Erase.', type: 'error' });
    }
  };

  const handleSync = async (id: string) => {
    try {
      await commandsApi.dispatch(id, 'FORCE_SYNC');
      setAlertMsg({ text: 'Sync request sent to device.', type: 'info' });
    } catch {
      setAlertMsg({ text: 'Failed to send sync command.', type: 'error' });
    }
  };

  const handleOpenEnrollment = (dev: Device | null = null) => {
    setEnrollmentDevice(dev);
    setEnrollmentOpen(true);
  };

  const onlineCount = devices.filter((d) => d.status === 'ONLINE').length;
  const offlineCount = devices.length - onlineCount;
  const lostCount = devices.filter((d) => d.is_lost_mode).length;

  const filteredDevices = devices.filter((d) => {
    const q = searchQuery.trim().toLowerCase();
    const matchesQuery =
      !q ||
      (d.device_name || '').toLowerCase().includes(q) ||
      (d.device_model || '').toLowerCase().includes(q) ||
      (d.sim_number || '').toLowerCase().includes(q);
    if (!matchesQuery) return false;
    if (statusFilter === 'ONLINE') return d.status === 'ONLINE';
    if (statusFilter === 'OFFLINE') return d.status !== 'ONLINE';
    if (statusFilter === 'LOST') return !!d.is_lost_mode;
    return true;
  });

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900 tracking-tight">Device Command Center</h1>
          <p className="text-sm text-slate-500 mt-0.5">
            {devices.length === 0
              ? 'Pair your Android phone to start real-time tracking & protection'
              : `Monitoring ${devices.length} enrolled ${devices.length === 1 ? 'device' : 'devices'}`}
          </p>
        </div>

        <div className="flex items-center space-x-2.5">
          <button
            onClick={fetchDevices}
            className="p-2.5 bg-white hover:bg-slate-100 text-slate-600 border border-slate-200 rounded-xl shadow-sm transition-colors cursor-pointer"
            title="Refresh Devices"
          >
            <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin text-indigo-600' : ''}`} />
          </button>

          <button
            onClick={() => handleOpenEnrollment(null)}
            className="inline-flex items-center space-x-2 px-4 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-sm font-semibold shadow-sm transition-all cursor-pointer"
          >
            <Plus className="w-4 h-4" />
            <span>Pair Device</span>
          </button>
        </div>
      </div>

      {/* Dismissible Feedback Toast */}
      {alertMsg && (
        <div
          className={`px-4 py-3 rounded-2xl border flex items-center justify-between text-xs font-medium shadow-sm ${
            alertMsg.type === 'error'
              ? 'bg-rose-50 border-rose-200 text-rose-800'
              : alertMsg.type === 'success'
              ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
              : 'bg-indigo-50 border-indigo-200 text-indigo-800'
          }`}
        >
          <div className="flex items-center space-x-2">
            {alertMsg.type === 'error' ? (
              <AlertCircle className="w-4 h-4 text-rose-600 shrink-0" />
            ) : (
              <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0" />
            )}
            <span>{alertMsg.text}</span>
          </div>
          <button
            type="button"
            onClick={() => setAlertMsg(null)}
            className="p-1 opacity-60 hover:opacity-100 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
      )}

      {/* Fleet Summary Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
        <div className="bg-white border border-slate-200 rounded-2xl p-4 shadow-sm flex items-center justify-between">
          <div>
            <div className="text-xs font-medium text-slate-500">Total Paired</div>
            <div className="text-2xl font-bold text-slate-900 mt-0.5">{devices.length}</div>
          </div>
          <div className="p-3 bg-indigo-50 text-indigo-600 rounded-xl">
            <Smartphone className="w-5 h-5" />
          </div>
        </div>

        <div className="bg-white border border-slate-200 rounded-2xl p-4 shadow-sm flex items-center justify-between">
          <div>
            <div className="text-xs font-medium text-slate-500">Online &amp; Active</div>
            <div className="text-2xl font-bold text-emerald-600 mt-0.5">{onlineCount}</div>
          </div>
          <div className="p-3 bg-emerald-50 text-emerald-600 rounded-xl">
            <ShieldCheck className="w-5 h-5" />
          </div>
        </div>

        <div className="bg-white border border-slate-200 rounded-2xl p-4 shadow-sm flex items-center justify-between">
          <div>
            <div className="text-xs font-medium text-slate-500">Offline / Standby</div>
            <div className="text-2xl font-bold text-slate-700 mt-0.5">{offlineCount}</div>
          </div>
          <div className="p-3 bg-rose-50 text-rose-600 rounded-xl">
            <Power className="w-5 h-5" />
          </div>
        </div>
      </div>

      {/* Live Diagnostics Panel */}
      <LiveDiagnosticsPanel deviceCount={devices.length} onlineCount={onlineCount} />

      {/* Main Content */}
      {loading ? (
        <div className="bg-white border border-slate-200 rounded-2xl p-12 text-center text-sm text-slate-500 shadow-sm">
          Loading your devices...
        </div>
      ) : devices.length === 0 ? (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-stretch">
          {/* Guided Onboarding Steps */}
          <div className="lg:col-span-7 bg-white border border-slate-200 rounded-3xl p-6 sm:p-8 shadow-sm flex flex-col justify-between space-y-6">
            <div className="space-y-2">
              <span className="inline-flex items-center px-2.5 py-1 rounded-full bg-indigo-50 text-indigo-700 text-xs font-semibold">
                Quick Setup Guide
              </span>
              <h2 className="text-2xl font-bold text-slate-900">Connect your first Android phone</h2>
              <p className="text-sm text-slate-500">
                Follow these three quick steps to start locating, ringing, locking, and monitoring your phone in real time.
              </p>
            </div>

            <div className="space-y-3">
              {[
                {
                  step: '1',
                  title: 'Install the AuraFind Android App',
                  desc: 'Scan the Download QR code on the right or tap Download APK below from your phone browser.',
                },
                {
                  step: '2',
                  title: 'Link Your Handset',
                  desc: 'Open AuraFind on your phone and tap Auto-Connect or Scan QR Code to pair with your account.',
                },
                {
                  step: '3',
                  title: 'Control Remotely Anytime',
                  desc: 'Track live GPS, trigger a 5-minute max-volume alarm, lock the screen, or stream live audio & camera.',
                },
              ].map((item) => (
                <div key={item.step} className="flex items-start space-x-3.5 p-3.5 rounded-2xl bg-slate-50 border border-slate-200/80">
                  <div className="w-7 h-7 rounded-full bg-indigo-600 text-white text-xs font-bold flex items-center justify-center shrink-0 mt-0.5">
                    {item.step}
                  </div>
                  <div>
                    <div className="text-sm font-semibold text-slate-900">{item.title}</div>
                    <div className="text-xs text-slate-500 mt-0.5 leading-relaxed">{item.desc}</div>
                  </div>
                </div>
              ))}
            </div>

            <div className="flex flex-wrap gap-3 pt-2">
              <button
                onClick={() => handleOpenEnrollment(null)}
                className="inline-flex items-center space-x-2 px-5 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-sm font-semibold shadow-sm transition-all cursor-pointer"
              >
                <Plus className="w-4 h-4" />
                <span>Pair via Modal</span>
              </button>
              <a
                href="/download/app.apk"
                download="AuraFind-Security.apk"
                className="inline-flex items-center space-x-2 px-5 py-2.5 bg-white hover:bg-slate-50 text-slate-700 border border-slate-300 rounded-xl text-sm font-semibold transition-all"
              >
                <Download className="w-4 h-4 text-indigo-600" />
                <span>Download Android APK</span>
              </a>
            </div>
          </div>

          {/* Interactive QR Card */}
          <div className="lg:col-span-5 bg-white border border-slate-200 rounded-3xl p-6 shadow-sm flex flex-col justify-between space-y-4">
            <div className="flex items-center justify-between">
              <div className="flex items-center space-x-2">
                <QrCode className="w-5 h-5 text-indigo-600" />
                <span className="text-sm font-bold text-slate-900">Mobile QR Setup</span>
              </div>
              <div className="flex bg-slate-100 rounded-lg p-0.5 text-xs font-semibold">
                <button
                  type="button"
                  onClick={() => setQrTab('download')}
                  className={`px-2.5 py-1 rounded-md transition-all cursor-pointer ${
                    qrTab === 'download' ? 'bg-white text-indigo-600 shadow-sm' : 'text-slate-500'
                  }`}
                >
                  Download APK
                </button>
                <button
                  type="button"
                  onClick={() => setQrTab('pair')}
                  className={`px-2.5 py-1 rounded-md transition-all cursor-pointer ${
                    qrTab === 'pair' ? 'bg-white text-indigo-600 shadow-sm' : 'text-slate-500'
                  }`}
                >
                  Instant Pair
                </button>
              </div>
            </div>

            <div className="flex flex-col items-center justify-center py-4 bg-slate-50 border border-slate-200 rounded-2xl">
              <div className="p-3 bg-white rounded-2xl border border-slate-200 shadow-sm">
                <img src={qrImageSrc} alt="AuraFind QR Code" className="w-44 h-44" />
              </div>
              <p className="text-xs text-slate-500 mt-3 text-center px-4">
                {qrTab === 'download'
                  ? 'Scan with your phone camera to download AuraFind.'
                  : 'Scan inside the AuraFind app to pair immediately.'}
              </p>
            </div>

            <div className="space-y-2">
              <label className="block text-[11px] font-semibold text-slate-500">Server Endpoint URL</label>
              <div className="flex items-center space-x-2">
                <input
                  type="text"
                  value={qrBaseUrl}
                  onChange={(e) => setQrBaseUrl(e.target.value)}
                  className="flex-1 bg-slate-50 border border-slate-200 rounded-xl px-3 py-2 text-xs text-slate-700 font-mono focus:outline-none focus:border-indigo-500"
                />
                <button
                  type="button"
                  onClick={handleCopyUrl}
                  className="px-3 py-2 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-semibold flex items-center space-x-1 cursor-pointer"
                >
                  {copiedUrl ? <Check className="w-3.5 h-3.5 text-emerald-600" /> : <Copy className="w-3.5 h-3.5" />}
                  <span>{copiedUrl ? 'Copied' : 'Copy'}</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      ) : (
        <div className="space-y-4">
          {/* Interactive Search & Filter Bar */}
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 bg-white border border-slate-200 rounded-2xl p-3 shadow-sm">
            <div className="relative flex-1 max-w-sm">
              <Search className="w-4 h-4 text-slate-400 absolute left-3 top-2.5" />
              <input
                type="text"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Search by device name, model, or SIM..."
                className="w-full bg-slate-50 border border-slate-200 rounded-xl pl-9 pr-8 py-2 text-xs text-slate-900 placeholder-slate-400 focus:outline-none focus:bg-white focus:border-indigo-500"
              />
              {searchQuery && (
                <button
                  type="button"
                  onClick={() => setSearchQuery('')}
                  className="absolute right-2.5 top-2 text-slate-400 hover:text-slate-700 cursor-pointer"
                >
                  <X className="w-4 h-4" />
                </button>
              )}
            </div>

            <div className="flex items-center space-x-1 bg-slate-100 border border-slate-200 rounded-xl p-1 text-xs font-semibold">
              {([
                ['ALL', `All (${devices.length})`],
                ['ONLINE', `Online (${onlineCount})`],
                ['OFFLINE', `Offline (${offlineCount})`],
                ['LOST', `Lost (${lostCount})`],
              ] as ['ALL' | 'ONLINE' | 'OFFLINE' | 'LOST', string][]).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => setStatusFilter(key)}
                  className={`px-3 py-1.5 rounded-lg transition-all cursor-pointer ${
                    statusFilter === key
                      ? 'bg-white text-indigo-600 shadow-sm'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          {filteredDevices.length === 0 ? (
            <div className="text-center py-12 bg-white border border-slate-200 rounded-2xl text-sm text-slate-500 shadow-sm">
              No devices match your current filter.
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-6">
              {filteredDevices.map((device) => (
                <DeviceCard
                  key={device.id}
                  device={device}
                  onLocate={handleLocate}
                  onRing={handleRing}
                  onStopRing={handleStopRing}
                  onToggleLostMode={handleToggleLostMode}
                  onSecureDevice={handleSecureDevice}
                  onEmergencyLockdown={handleEmergencyLockdown}
                  onFakeShutdown={handleFakeShutdown}
                  onWipeDevice={handleWipeDevice}
                  onSync={handleSync}
                  onTakeSelfie={handleTakeSelfie}
                  onOpenLiveCamera={(dev) => setActiveCameraDevice(dev)}
                  onOpenScreenMirror={(dev) => setActiveScreenMirrorDevice(dev)}
                  onOpenVoiceCall={(dev) => setActiveVoiceDevice(dev)}
                  onOpenTts={(dev) => setActiveTtsDevice(dev)}
                  onOpenPoliceReport={(dev) => setActiveReportDevice(dev)}
                  onOpenPairing={(dev) => handleOpenEnrollment(dev)}
                />
              ))}
            </div>
          )}
        </div>
      )}

      {activeScreenMirrorDevice && (
        <LiveScreenMirrorModal device={activeScreenMirrorDevice} onClose={() => setActiveScreenMirrorDevice(null)} />
      )}
      {activeCameraDevice && (
        <LiveCameraStreamModal device={activeCameraDevice} onClose={() => setActiveCameraDevice(null)} />
      )}
      {activeVoiceDevice && (
        <VoiceCallModal device={activeVoiceDevice} onClose={() => setActiveVoiceDevice(null)} />
      )}
      {activeTtsDevice && (
        <TtsVoiceModal device={activeTtsDevice} onClose={() => setActiveTtsDevice(null)} />
      )}
      {activeReportDevice && (
        <PoliceReportModal device={activeReportDevice} onClose={() => setActiveReportDevice(null)} />
      )}
      <DeviceEnrollmentModal
        isOpen={enrollmentOpen}
        onClose={() => setEnrollmentOpen(false)}
        onEnrolled={() => fetchDevices()}
        existingDevice={enrollmentDevice}
      />
    </div>
  );
};
