import { useState } from 'react';
import { Loader2 } from 'lucide-react';
import { syncService } from '../services/syncService';

interface ChangePasswordScreenProps {
  userEmail?: string;
  onPasswordUpdated: () => Promise<void>;
  onSignOut: () => Promise<void>;
}

export function ChangePasswordScreen({
  userEmail,
  onPasswordUpdated,
  onSignOut,
}: ChangePasswordScreenProps) {
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMessage(null);

    if (newPassword.length < 6) {
      setErrorMessage('A nova senha deve ter pelo menos 6 caracteres.');
      return;
    }

    if (newPassword !== confirmPassword) {
      setErrorMessage('As senhas não conferem.');
      return;
    }

    setBusy(true);
    try {
      const result = await syncService.updatePasswordAndClearTempFlag(newPassword);
      if (result.error) {
        setErrorMessage(result.error);
        return;
      }
      await onPasswordUpdated();
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="flex min-h-screen flex-col items-center justify-center bg-[#0A0B0E] px-4 py-10 text-[#F4F4F6]">
      <div className="w-full max-w-sm">
        <div className="mb-8 flex flex-col items-center text-center">
          <img
            src="/logo.png"
            alt="Akasha"
            className="h-10 w-10 rounded-xl border border-white/10 object-cover"
          />
          <h1
            className="mt-4 text-2xl font-semibold tracking-tight text-[#F4F4F6]"
            style={{ fontFamily: 'var(--font-serif)' }}
          >
            Definir senha definitiva
          </h1>
          <p className="mt-1.5 text-xs text-[#8E939E]">
            {userEmail ? `${userEmail} · ` : ''}
            Você entrou com uma senha temporária. Escolha sua nova senha para continuar.
          </p>
        </div>

        <div className="rounded-2xl border border-white/[0.08] bg-[#13151A] p-6">
          <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
            <div>
              <label
                htmlFor="new-password"
                className="mb-1.5 block text-[11px] font-medium text-[#8E939E]"
              >
                Nova senha
              </label>
              <input
                id="new-password"
                type="password"
                required
                minLength={6}
                autoComplete="new-password"
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                placeholder="Mínimo 6 caracteres"
                className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
              />
            </div>

            <div>
              <label
                htmlFor="confirm-password"
                className="mb-1.5 block text-[11px] font-medium text-[#8E939E]"
              >
                Confirmar nova senha
              </label>
              <input
                id="confirm-password"
                type="password"
                required
                minLength={6}
                autoComplete="new-password"
                value={confirmPassword}
                onChange={(e) => setConfirmPassword(e.target.value)}
                placeholder="Repita a nova senha"
                className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
              />
            </div>

            {errorMessage && (
              <p className="rounded-xl border border-red-500/25 bg-red-500/10 px-3 py-2 text-xs font-medium text-red-400">
                {errorMessage}
              </p>
            )}

            <button
              type="submit"
              disabled={busy}
              className="mt-1 flex w-full items-center justify-center gap-2 rounded-xl bg-[#F4F4F6] py-3 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white active:scale-[0.99] disabled:opacity-50"
            >
              {busy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              Salvar senha e continuar
            </button>
          </form>
        </div>

        <button
          type="button"
          onClick={() => void onSignOut()}
          className="mx-auto mt-5 block text-xs font-medium text-[#6E737E] transition hover:text-[#F4F4F6]"
        >
          Sair da conta
        </button>
      </div>
    </div>
  );
}
