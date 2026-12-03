/**
 * Criptografia AES-256-GCM para arquivos baixados offline (.cbz, .zip, .pdf).
 *
 * Formato binário armazenado em disco/IndexedDB:
 * [0..3]  Magic bytes: "ALXE" (0x41 0x4C 0x58 0x45)
 * [4]     Versão do formato: 0x01
 * [5..16] IV aleatório de 96 bits (12 bytes) único por arquivo
 * [17..]  Ciphertext + Auth Tag GCM (128 bits)
 */

const MAGIC_BYTES = new Uint8Array([0x41, 0x4c, 0x58, 0x45]); // "ALXE"
const FORMAT_VERSION = 1;
const IV_LENGTH = 12;
const HEADER_LENGTH = MAGIC_BYTES.length + 1 + IV_LENGTH; // 17 bytes

interface KeyStoreAdapter {
  getKey: () => Promise<unknown | null>;
  saveKey: (value: unknown) => Promise<void>;
}

let cachedCryptoKey: CryptoKey | null = null;

function ensureSubtleCrypto(): SubtleCrypto {
  const subtle = globalThis.crypto?.subtle;
  if (!subtle) {
    throw new Error(
      'Web Crypto API (crypto.subtle) indisponível neste contexto. Use HTTPS ou localhost.'
    );
  }
  return subtle;
}

async function getOrCreateEncryptionKey(
  store: KeyStoreAdapter
): Promise<CryptoKey> {
  if (cachedCryptoKey) {
    return cachedCryptoKey;
  }

  const subtle = ensureSubtleCrypto();
  const stored = await store.getKey();

  if (stored instanceof CryptoKey) {
    cachedCryptoKey = stored;
    return stored;
  }

  // Fallback para WebViews que armazenaram chave raw em ArrayBuffer/Uint8Array
  if (stored instanceof ArrayBuffer || stored instanceof Uint8Array) {
    const rawBytes =
      stored instanceof Uint8Array
        ? new Uint8Array(stored)
        : new Uint8Array(stored);
    const imported = await subtle.importKey(
      'raw',
      rawBytes,
      { name: 'AES-GCM' },
      false,
      ['encrypt', 'decrypt']
    );
    cachedCryptoKey = imported;
    return imported;
  }

  // Gera chave AES-256-GCM não-exportável (preferencial)
  try {
    const nonExtractableKey = await subtle.generateKey(
      { name: 'AES-GCM', length: 256 },
      false,
      ['encrypt', 'decrypt']
    );
    await store.saveKey(nonExtractableKey);
    cachedCryptoKey = nonExtractableKey;
    return nonExtractableKey;
  } catch {
    // Fallback se o IndexedDB do ambiente não suportar structured clone de CryptoKey
    const extractableKey = await subtle.generateKey(
      { name: 'AES-GCM', length: 256 },
      true,
      ['encrypt', 'decrypt']
    );
    const raw = await subtle.exportKey('raw', extractableKey);
    await store.saveKey(new Uint8Array(raw));
    cachedCryptoKey = extractableKey;
    return extractableKey;
  }
}

export function isEncryptedPayload(bytes: Uint8Array): boolean {
  if (bytes.byteLength <= HEADER_LENGTH) return false;
  for (let i = 0; i < MAGIC_BYTES.length; i++) {
    if (bytes[i] !== MAGIC_BYTES[i]) return false;
  }
  return bytes[MAGIC_BYTES.length] === FORMAT_VERSION;
}

export async function encryptBlob(
  plainBlob: Blob,
  store: KeyStoreAdapter
): Promise<Blob> {
  const subtle = ensureSubtleCrypto();
  const key = await getOrCreateEncryptionKey(store);

  const plainBuffer = await plainBlob.arrayBuffer();
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(IV_LENGTH));

  const cipherBuffer = await subtle.encrypt(
    { name: 'AES-GCM', iv },
    key,
    plainBuffer
  );

  const cipherBytes = new Uint8Array(cipherBuffer);
  const output = new Uint8Array(HEADER_LENGTH + cipherBytes.byteLength);
  output.set(MAGIC_BYTES, 0);
  output[MAGIC_BYTES.length] = FORMAT_VERSION;
  output.set(iv, MAGIC_BYTES.length + 1);
  output.set(cipherBytes, HEADER_LENGTH);

  return new Blob([output], { type: 'application/octet-stream' });
}

export async function decryptBlob(
  storedBlob: Blob,
  outputMimeType: string,
  store: KeyStoreAdapter
): Promise<{ blob: Blob; wasEncrypted: boolean }> {
  const storedBuffer = await storedBlob.arrayBuffer();
  const storedBytes = new Uint8Array(storedBuffer);

  if (!isEncryptedPayload(storedBytes)) {
    // Compatibilidade com downloads legados (anteriores à criptografia)
    return {
      blob: new Blob([storedBytes], { type: outputMimeType }),
      wasEncrypted: false,
    };
  }

  const subtle = ensureSubtleCrypto();
  const key = await getOrCreateEncryptionKey(store);

  const iv = storedBytes.slice(
    MAGIC_BYTES.length + 1,
    MAGIC_BYTES.length + 1 + IV_LENGTH
  );
  const cipherBytes = storedBytes.slice(HEADER_LENGTH);

  const plainBuffer = await subtle.decrypt(
    { name: 'AES-GCM', iv },
    key,
    cipherBytes
  );

  return {
    blob: new Blob([plainBuffer], { type: outputMimeType }),
    wasEncrypted: true,
  };
}
