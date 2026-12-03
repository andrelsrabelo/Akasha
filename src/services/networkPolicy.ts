export type DownloadNetworkMode = 'wifi_only' | 'any';

interface NetworkInformationLike {
  type?: string;
  effectiveType?: string;
  saveData?: boolean;
}

interface NavigatorWithConnection extends Navigator {
  connection?: NetworkInformationLike;
  mozConnection?: NetworkInformationLike;
  webkitConnection?: NetworkInformationLike;
}

function getNetworkConnection(): NetworkInformationLike | undefined {
  const nav = navigator as NavigatorWithConnection;
  return nav.connection ?? nav.mozConnection ?? nav.webkitConnection;
}

/**
 * Detecta se o dispositivo está conectado via rede móvel (4G/5G/celular).
 * Em Android WebView (Capacitor) e Chrome mobile, `navigator.connection.type`
 * retorna `'cellular'` em dados móveis e `'wifi'` no Wi-Fi.
 */
export function isCellularConnection(): boolean {
  const conn = getNetworkConnection();
  if (!conn) return false;
  return conn.type === 'cellular';
}

export function canDownloadOnCurrentNetwork(mode: DownloadNetworkMode): {
  allowed: boolean;
  reason?: string;
} {
  if (typeof navigator !== 'undefined' && !navigator.onLine) {
    return {
      allowed: false,
      reason: 'Sem conexão com a internet para realizar o download.',
    };
  }

  if (mode === 'wifi_only' && isCellularConnection()) {
    return {
      allowed: false,
      reason:
        'Downloads configurados apenas para Wi-Fi. Conecte-se ao Wi-Fi ou permita rede móvel em Conta e Biblioteca.',
    };
  }

  return { allowed: true };
}
