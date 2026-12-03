import { useEffect, useState } from 'react';

interface PublisherLogoProps {
  logoUrl?: string;
  name: string;
  shortCode: string;
  accentColor: string;
  size?: 'sm' | 'md';
}

export function PublisherLogo({
  logoUrl,
  name,
  shortCode,
  accentColor,
  size = 'sm',
}: PublisherLogoProps) {
  const [imgFailed, setImgFailed] = useState(false);

  useEffect(() => {
    setImgFailed(false);
  }, [logoUrl]);

  if (logoUrl && !imgFailed) {
    return (
      <img
        src={logoUrl}
        alt={name}
        loading="lazy"
        onError={() => setImgFailed(true)}
        className={
          size === 'md'
            ? 'h-11 w-[72px] shrink-0 rounded-xl object-contain'
            : 'h-9 w-14 shrink-0 rounded-lg object-contain'
        }
      />
    );
  }

  return (
    <div
      className={
        size === 'md'
          ? 'flex h-11 min-w-[48px] shrink-0 items-center justify-center rounded-xl px-3 text-xs font-bold tracking-tight text-white'
          : 'flex h-9 min-w-[40px] shrink-0 items-center justify-center rounded-lg px-2.5 text-[11px] font-bold tracking-tight text-white'
      }
      style={{ backgroundColor: accentColor }}
    >
      {shortCode}
    </div>
  );
}
