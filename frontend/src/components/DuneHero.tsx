/** Decorative gradient strip with a dune-ridge silhouette and a sand sun. Hidden from assistive tech. */
export function DuneHero({ large = false }: { large?: boolean }) {
  return (
    <div className={`hero${large ? ' hero-lg' : ''}`} aria-hidden="true">
      <span className="hero-sun" />
      <svg viewBox="0 0 1200 120" preserveAspectRatio="none" focusable="false">
        <path className="dune-1" d="M0 70 C150 30 300 40 450 70 C600 100 750 40 900 55 C1050 70 1130 50 1200 40 L1200 120 L0 120Z" />
        <path className="dune-2" d="M0 90 C150 60 320 70 480 92 C640 112 800 70 960 80 C1080 88 1150 78 1200 70 L1200 120 L0 120Z" />
        <path className="dune-3" d="M0 108 C200 90 360 100 540 110 C720 120 900 98 1060 104 C1130 106 1170 104 1200 100 L1200 120 L0 120Z" />
      </svg>
    </div>
  );
}
