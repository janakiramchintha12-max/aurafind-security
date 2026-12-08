import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Camera, Clock, Mic, RefreshCw, ShieldAlert, Trash2, Video } from 'lucide-react';
import { AudioRecording, Device, Snapshot, VideoRecording } from '../types';
import { audioApi, connectWebSocket, snapshotsApi, videoApi } from '../services/api';

interface EvidenceVaultPanelProps {
  devices: Device[];
}

type MediaFilter = 'ALL' | 'PHOTO' | 'VIDEO' | 'AUDIO';

type VaultItem =
  | { kind: 'PHOTO'; id: string; deviceId: string; deviceName: string; timestamp: string; data: Snapshot }
  | { kind: 'VIDEO'; id: string; deviceId: string; deviceName: string; timestamp: string; data: VideoRecording }
  | { kind: 'AUDIO'; id: string; deviceId: string; deviceName: string; timestamp: string; data: AudioRecording };

export const EvidenceVaultPanel: React.FC<EvidenceVaultPanelProps> = ({ devices }) => {
  const [filter, setFilter] = useState<MediaFilter>('ALL');
  const [items, setItems] = useState<VaultItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [deletingKey, setDeletingKey] = useState<string | null>(null);
  const [previewImage, setPreviewImage] = useState<string | null>(null);

  const deviceNameMap = useMemo(() => {
    const map: Record<string, string> = {};
    for (const d of devices) {
      map[d.id] = d.device_name || d.device_model || 'Android Device';
    }
    return map;
  }, [devices]);

  const fetchAllEvidence = useCallback(async () => {
    if (devices.length === 0) {
      setItems([]);
      return;
    }
    setLoading(true);
    try {
      const merged: VaultItem[] = [];
      await Promise.all(
        devices.map(async (dev) => {
          const name = dev.device_name || dev.device_model || 'Android Device';
          const [snaps, vids, auds] = await Promise.all([
            snapshotsApi.list(dev.id).catch(() => [] as Snapshot[]),
            videoApi.listRecordings(dev.id).catch(() => [] as VideoRecording[]),
            audioApi.listRecordings(dev.id).catch(() => [] as AudioRecording[]),
          ]);
          for (const s of snaps) {
            merged.push({ kind: 'PHOTO', id: s.id, deviceId: dev.id, deviceName: name, timestamp: s.timestamp, data: s });
          }
          for (const v of vids) {
            merged.push({ kind: 'VIDEO', id: v.id, deviceId: dev.id, deviceName: name, timestamp: v.created_at, data: v });
          }
          for (const a of auds) {
            merged.push({ kind: 'AUDIO', id: a.id, deviceId: dev.id, deviceName: name, timestamp: a.created_at, data: a });
          }
        })
      );
      merged.sort((a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime());
      setItems(merged);
    } finally {
      setLoading(false);
    }
  }, [devices]);

  useEffect(() => {
    fetchAllEvidence();
  }, [fetchAllEvidence]);

  useEffect(() => {
    const cleanup = connectWebSocket((evt) => {
      if (
        evt?.event === 'NEW_SNAPSHOT' ||
        evt?.event === 'INTRUDER_ALERT' ||
        evt?.event === 'NEW_VIDEO_RECORDING' ||
        evt?.event === 'NEW_AUDIO_RECORDING'
      ) {
        fetchAllEvidence();
      }
    });
    return () => cleanup();
  }, [fetchAllEvidence]);

  const handleDelete = async (item: VaultItem) => {
    const key = `${item.kind}-${item.id}`;
    setDeletingKey(key);
    try {
      if (item.kind === 'PHOTO') {
        await snapshotsApi.delete(item.deviceId, item.id);
      } else if (item.kind === 'VIDEO') {
        await videoApi.deleteRecording(item.deviceId, item.id);
      } else {
        await audioApi.deleteRecording(item.deviceId, item.id);
      }
      setItems((prev) => prev.filter((x) => `${x.kind}-${x.id}` !== key));
    } catch (err) {
      console.error('Failed to delete evidence item', err);
    } finally {
      setDeletingKey(null);
    }
  };

  const filteredItems = useMemo(() => {
    if (filter === 'ALL') return items;
    return items.filter((item) => item.kind === filter);
  }, [items, filter]);

  const authToken = localStorage.getItem('token') || localStorage.getItem('access_token') || '';

  if (devices.length === 0) return null;

  return (
    <div className="mt-8 bg-slate-900/70 border border-slate-800 rounded-2xl p-5">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 mb-4">
        <div>
          <h2 className="text-lg font-bold text-white flex items-center gap-2">
            <ShieldAlert className="w-5 h-5 text-cyan-400" />
            <span>Evidence Vault (Pre-Offline & Live Captures)</span>
          </h2>
          <p className="text-xs text-slate-400">
            Captured photos, audio, and video clips appear here automatically and stay stored until you delete them.
          </p>
        </div>

        <div className="flex items-center gap-2 flex-wrap">
          {(['ALL', 'PHOTO', 'VIDEO', 'AUDIO'] as MediaFilter[]).map((tab) => (
            <button
              key={tab}
              onClick={() => setFilter(tab)}
              className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors ${
                filter === tab
                  ? 'bg-cyan-600 text-white'
                  : 'bg-slate-800 text-slate-300 hover:bg-slate-700'
              }`}
            >
              {tab === 'ALL' ? `All (${items.length})` : tab}
            </button>
          ))}
          <button
            onClick={fetchAllEvidence}
            disabled={loading}
            className="px-2.5 py-1.5 rounded-lg text-xs font-semibold bg-slate-800 hover:bg-slate-700 text-slate-200 flex items-center gap-1"
            title="Refresh vault"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            <span>Refresh</span>
          </button>
        </div>
      </div>

      {filteredItems.length === 0 ? (
        <div className="text-center py-8 text-xs text-slate-400 border border-dashed border-slate-800 rounded-xl">
          No captured photos, audio, or video clips stored yet.
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {filteredItems.map((item) => {
            const key = `${item.kind}-${item.id}`;
            const labelName = deviceNameMap[item.deviceId] || item.deviceName;
            return (
              <div
                key={key}
                className="bg-slate-950/70 border border-slate-800 rounded-xl p-3 flex flex-col gap-2.5"
              >
                <div className="flex items-center justify-between gap-2 text-xs">
                  <div className="flex items-center gap-1.5 min-w-0">
                    {item.kind === 'PHOTO' && <Camera className="w-3.5 h-3.5 text-cyan-400 shrink-0" />}
                    {item.kind === 'VIDEO' && <Video className="w-3.5 h-3.5 text-emerald-400 shrink-0" />}
                    {item.kind === 'AUDIO' && <Mic className="w-3.5 h-3.5 text-amber-400 shrink-0" />}
                    <span className="font-semibold text-white truncate">{labelName}</span>
                    {item.kind === 'PHOTO' && item.data.is_intruder_alert && (
                      <span className="px-1.5 py-0.5 rounded bg-rose-500/20 text-rose-300 text-[9px] font-bold uppercase shrink-0">
                        Alert
                      </span>
                    )}
                  </div>
                  <button
                    onClick={() => handleDelete(item)}
                    disabled={deletingKey === key}
                    className="p-1.5 rounded-lg text-slate-400 hover:text-rose-400 hover:bg-rose-500/10 transition-colors shrink-0"
                    title="Delete permanently"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>

                {item.kind === 'PHOTO' && (
                  <img
                    src={item.data.image_data}
                    alt="Captured snapshot"
                    onClick={() => setPreviewImage(item.data.image_data)}
                    className="w-full h-44 object-cover rounded-lg border border-slate-800 cursor-pointer hover:opacity-90 transition-opacity"
                  />
                )}

                {item.kind === 'VIDEO' && (
                  <video
                    controls
                    preload="metadata"
                    poster={item.data.thumbnail_data || undefined}
                    src={`${videoApi.getStreamUrl(item.deviceId, item.id)}?token=${encodeURIComponent(authToken)}`}
                    className="w-full h-44 rounded-lg border border-slate-800 bg-black"
                  />
                )}

                {item.kind === 'AUDIO' && (
                  <div className="py-3 px-2 rounded-lg bg-slate-900 border border-slate-800">
                    <audio
                      controls
                      preload="metadata"
                      src={`${audioApi.getStreamUrl(item.deviceId, item.id)}?token=${encodeURIComponent(authToken)}`}
                      className="w-full h-9"
                    />
                  </div>
                )}

                <div className="flex items-center justify-between text-[11px] text-slate-400">
                  <span className="flex items-center gap-1">
                    <Clock className="w-3 h-3" />
                    {new Date(item.timestamp).toLocaleString()}
                  </span>
                  {item.kind !== 'PHOTO' && item.data.duration_seconds ? (
                    <span className="font-mono text-slate-300">{Math.round(item.data.duration_seconds)}s</span>
                  ) : null}
                </div>
              </div>
            );
          })}
        </div>
      )}

      {previewImage && (
        <div
          onClick={() => setPreviewImage(null)}
          className="fixed inset-0 z-50 bg-black/80 backdrop-blur-sm flex items-center justify-center p-4"
        >
          <img
            src={previewImage}
            alt="Full preview"
            className="max-w-full max-h-[88vh] rounded-xl border border-slate-700 shadow-2xl"
          />
        </div>
      )}
    </div>
  );
};
