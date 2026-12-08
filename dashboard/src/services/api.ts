import axios from 'axios';
import { Device, LocationRecord, Command, Geofence, GeofenceEvent, AuditLog, Snapshot, AudioRecording, VideoRecording } from '../types';

const getBaseUrl = () => {
  if (typeof window !== 'undefined') {
    return `${window.location.origin}/api/v1`;
  }
  return '/api/v1';
};

const API_BASE_URL = getBaseUrl();

const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
});

api.interceptors.request.use((config) => {
  const token = localStorage.getItem('token') || localStorage.getItem('access_token');
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

export const authApi = {
  login: async (username: string, password: string) => {
    const res = await api.post('/auth/login', { username, password });
    if (res.data?.access_token) {
      localStorage.setItem('token', res.data.access_token);
      localStorage.setItem('access_token', res.data.access_token);
    }
    return res.data;
  },
  register: async (username: string, password: string, fullName?: string) => {
    const res = await api.post('/auth/register', { username, password, full_name: fullName });
    return res.data;
  },
  me: async () => {
    const res = await api.get('/auth/me');
    return res.data;
  },
  getMe: async () => {
    const res = await api.get('/auth/me');
    return res.data;
  },
  changePassword: async (currentPassword: string, newPassword: string) => {
    const res = await api.post('/auth/change-password', {
      current_password: currentPassword,
      new_password: newPassword
    });
    return res.data;
  },
  logout: async () => {
    try {
      await api.post('/auth/logout');
    } catch (e) {
      // Ignore network errors on logout
    } finally {
      localStorage.removeItem('token');
      localStorage.removeItem('access_token');
    }
  }
};

export const devicesApi = {
  list: async (): Promise<Device[]> => {
    const res = await api.get('/devices');
    return res.data;
  },
  get: async (id: string): Promise<Device> => {
    const res = await api.get(`/devices/${id}`);
    return res.data;
  },
  register: async (deviceName: string, deviceModel: string, androidVersion: string): Promise<Device> => {
    const res = await api.post('/devices/register', {
      device_name: deviceName,
      device_model: deviceModel,
      android_version: androidVersion,
    });
    return res.data;
  },
  update: async (id: string, updates: Partial<Device>): Promise<Device> => {
    const res = await api.patch(`/devices/${id}`, updates);
    return res.data;
  },
  delete: async (id: string): Promise<void> => {
    await api.delete(`/devices/${id}`);
  },
  revoke: async (id: string): Promise<any> => {
    const res = await api.post(`/devices/${id}/revoke`);
    return res.data;
  },
  purgeAll: async (): Promise<any> => {
    const res = await api.post('/devices/purge-all');
    return res.data;
  },
};

export const locationsApi = {
  getLatest: async (deviceId: string): Promise<LocationRecord> => {
    const res = await api.get(`/devices/${deviceId}/locations/latest`);
    return res.data;
  },
  getHistory: async (deviceId: string, range: string = 'all', startDate?: string, endDate?: string, hours?: number, limit: number = 10000): Promise<LocationRecord[]> => {
    const params: any = { range, limit };
    if (hours) params.hours = hours;
    if (startDate) params.start_date = startDate;
    if (endDate) params.end_date = endDate;
    const res = await api.get(`/devices/${deviceId}/locations/history`, { params });
    return res.data;
  },
};

export const commandsApi = {
  dispatch: async (deviceId: string, commandType: string, payload?: object): Promise<Command> => {
    const res = await api.post(`/devices/${deviceId}/commands`, {
      command_type: commandType,
      payload: payload ? JSON.stringify(payload) : '{}',
    });
    return res.data;
  },
  list: async (deviceId: string): Promise<Command[]> => {
    const res = await api.get(`/devices/${deviceId}/commands`);
    return res.data;
  },
};

export const snapshotsApi = {
  list: async (deviceId: string): Promise<Snapshot[]> => {
    const res = await api.get(`/devices/${deviceId}/snapshots`);
    return res.data;
  },
  delete: async (deviceId: string, snapshotId: string): Promise<void> => {
    await api.delete(`/devices/${deviceId}/snapshots/${snapshotId}`);
  },
};

export const cameraApi = {
  getLatestFrame: async (deviceId: string) => {
    const res = await api.get(`/devices/${deviceId}/camera/latest`);
    return res.data;
  },
  triggerCapture: async (deviceId: string, facing: string = 'FRONT') => {
    const res = await api.post(`/devices/${deviceId}/camera/capture`, { facing });
    return res.data;
  }
};

export const audioApi = {
  sendDashboardAudio: async (deviceId: string, base64Pcm: string) => {
    const res = await api.post(`/devices/${deviceId}/audio/dashboard_send`, {
      audio_data: base64Pcm,
      direction: 'DASHBOARD_TO_DEVICE'
    });
    return res.data;
  },
  pollIncomingAudio: async (deviceId: string): Promise<string[]> => {
    const res = await api.get(`/devices/${deviceId}/audio/dashboard_poll`);
    return res.data;
  },
  listRecordings: async (deviceId: string): Promise<AudioRecording[]> => {
    const res = await api.get(`/devices/${deviceId}/audio/recordings`);
    return res.data;
  },
  deleteRecording: async (deviceId: string, recordingId: string): Promise<void> => {
    await api.delete(`/devices/${deviceId}/audio/recordings/${recordingId}`);
  },
  getStreamUrl: (deviceId: string, recordingId: string): string => {
    return `/api/v1/devices/${deviceId}/audio/recordings/${recordingId}/stream`;
  }
};

export const videoApi = {
  listRecordings: async (deviceId: string): Promise<VideoRecording[]> => {
    const res = await api.get(`/devices/${deviceId}/video/recordings`);
    return res.data;
  },
  deleteRecording: async (deviceId: string, recordingId: string): Promise<void> => {
    await api.delete(`/devices/${deviceId}/video/recordings/${recordingId}`);
  },
  getStreamUrl: (deviceId: string, recordingId: string): string => {
    return `/api/v1/devices/${deviceId}/video/recordings/${recordingId}/stream`;
  }
};

export const geofencesApi = {
  list: async (): Promise<Geofence[]> => {
    const res = await api.get('/geofences');
    return res.data;
  },
  create: async (name: string, latitude: number, longitude: number, radiusMeters: number, description?: string): Promise<Geofence> => {
    const res = await api.post('/geofences', {
      name,
      latitude,
      longitude,
      radius_meters: radiusMeters,
      description,
    });
    return res.data;
  },
  delete: async (id: string): Promise<void> => {
    await api.delete(`/geofences/${id}`);
  },
  getEvents: async (): Promise<GeofenceEvent[]> => {
    const res = await api.get('/geofences/events');
    return res.data;
  },
  listEvents: async (): Promise<GeofenceEvent[]> => {
    const res = await api.get('/geofences/events');
    return res.data;
  }
};

export const auditApi = {
  list: async (): Promise<AuditLog[]> => {
    const res = await api.get('/audit-logs');
    return res.data;
  },
};

export const screenApi = {
  getLatestFrame: async (deviceId: string) => {
    const res = await api.get(`/devices/${deviceId}/screen/latest`);
    return res.data;
  },
  getMjpegUrl: (deviceId: string) => {
    return `${API_BASE_URL}/devices/${deviceId}/screen/mjpeg`;
  }
};

export const parentalApi = {
  getAppUsage: async (deviceId: string) => {
    const res = await api.get(`/devices/${deviceId}/usage`);
    return res.data;
  },
  getNotifications: async (deviceId: string) => {
    const res = await api.get(`/devices/${deviceId}/notifications`);
    return res.data;
  }
};

export function connectWebSocket(onMessage: (data: any) => void): () => void {
  const token = localStorage.getItem('token');
  if (!token) return () => {};

  const host = typeof window !== 'undefined' ? window.location.host : '127.0.0.1:8000';
  const protocol = typeof window !== 'undefined' && window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const wsUrl = `${protocol}//${host}/api/v1/ws?token=${token}`;
  
  try {
    const ws = new WebSocket(wsUrl);

    ws.onmessage = (event) => {
      try {
        const data = JSON.parse(event.data);
        onMessage(data);
      } catch (e) {
        console.error('Failed to parse WS message', e);
      }
    };

    return () => {
      ws.close();
    };
  } catch (e) {
    return () => {};
  }
}
