import { useState } from 'react';
import { Loader2 } from 'lucide-react';
import { isSupabaseConfigured } from '../lib/supabase';
import { syncService } from '../services/syncService';

interface LoginScreenProps {
  onAuthenticated: () => Promise<void>;
}

export function LoginScreen({ onAuthenticated }: LoginScreenProps) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setErrorMessage(null);

    try {
      const result = await syncService.signInWithEmail(email.trim(), password);
      if (result.error) {
        setErrorMessage(result.error);
        return;
      }
      await onAuthenticated();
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
            className="h-11 w-11 rounded-xl border border-white/10 object-cover"
          />
          <h1
            className="mt-4 text-3xl font-semibold tracking-tight text-[#F4F4F6]"
            style={{ fontFamily: 'var(--font-serif)' }}
          >
            Akasha
          </h1>
          <p className="mt-1.5 text-xs text-[#8E939E]">
            Entre na sua conta para acessar sua biblioteca
          </p>
        </div>

        <div className="rounded-2xl border border-white/[0.08] bg-[#13151A] p-6">
          <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
            <div>
              <label
                htmlFor="login-email"
                className="mb-1.5 block text-[11px] font-medium text-[#8E939E]"
              >
                E-mail
              </label>
              <input
                id="login-email"
                type="email"
                required
                autoComplete="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="voce@exemplo.com"
                className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
              />
            </div>

            <div>
              <label
                htmlFor="login-password"
                className="mb-1.5 block text-[11px] font-medium text-[#8E939E]"
              >
                Senha
              </label>
              <input
                id="login-password"
                type="password"
                required
                minLength={6}
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="Digite sua senha"
                className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
              />
            </div>

            {errorMessage && (
              <p className="rounded-xl border border-red-500/25 bg-red-500/10 px-3 py-2 text-xs font-medium text-red-400">
                {errorMessage}
              </p>
            )}

            {!isSupabaseConfigured && (
              <p className="rounded-xl border border-amber-500/25 bg-amber-500/10 px-3 py-2 text-xs text-amber-300">
                Supabase não configurado no ambiente (.env).
              </p>
            )}

            <button
              type="submit"
              disabled={busy || !isSupabaseConfigured}
              className="mt-1 flex w-full items-center justify-center gap-2 rounded-xl bg-[#F4F4F6] py-3 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white active:scale-[0.99] disabled:opacity-50"
            >
              {busy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              Entrar
            </button>
          </form>
        </div>

        <p className="mt-6 text-center text-[11px] text-[#6E737E]">
          Acesso restrito a contas cadastradas
        </p>
      </div>
    </div>
  );
}
