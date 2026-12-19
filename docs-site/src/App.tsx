import { useEffect, useMemo, useRef, useState } from "react";
import { SECTIONS, UI, type Lang } from "./content";

const logo = `${import.meta.env.BASE_URL}logo.svg`;

export default function App() {
  const [lang, setLang] = useState<Lang>(() => {
    const s = localStorage.getItem("shizaki-lang");
    return s === "en" || s === "zh" ? s : "id";
  });
  const [theme, setTheme] = useState(() => localStorage.getItem("shizaki-theme") || "dark");
  const [query, setQuery] = useState("");
  const [menu, setMenu] = useState(false);
  const [active, setActive] = useState(SECTIONS[0].id);
  const [top, setTop] = useState(false);
  const mainRef = useRef<HTMLElement>(null);
  const t = UI[lang];

  useEffect(() => {
    localStorage.setItem("shizaki-lang", lang);
    document.documentElement.lang = lang === "zh" ? "zh-CN" : lang;
    document.title = t.title;
  }, [lang, t.title]);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    localStorage.setItem("shizaki-theme", theme);
  }, [theme]);

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return SECTIONS;
    return SECTIONS.filter((s) =>
      (s.title[lang] + " " + s.body[lang].replace(/<[^>]+>/g, " ")).toLowerCase().includes(q));
  }, [query, lang]);

  useEffect(() => {
    const io = new IntersectionObserver((es) => es.forEach((e) => {
      if (e.isIntersecting) { e.target.classList.add("in"); setActive(e.target.id); }
    }), { rootMargin: "-25% 0px -60% 0px" });
    mainRef.current?.querySelectorAll("section").forEach((s) => io.observe(s));
    return () => io.disconnect();
  }, [visible, lang]);

  useEffect(() => {
    const on = () => setTop(scrollY > 600);
    addEventListener("scroll", on, { passive: true });
    return () => removeEventListener("scroll", on);
  }, []);

  return (
    <>
      <div className="orb a" /><div className="orb b" />
      <header><div className="bar">
        <button className="iconbtn" id="menuBtn" aria-label="Menu" onClick={() => setMenu(!menu)}><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"><path d="M4 6h16M4 12h16M4 18h16"/></svg></button>
        <img src={logo} alt="Shizaki" />
        <div className="brand">Shizaki<small>Xbibz Official Technology ID</small></div>
        <div className="spacer" />
        <div className="seg" role="group" aria-label="Language">
          {(["id", "en", "zh"] as Lang[]).map((l) => (
            <button key={l} className={lang === l ? "active" : ""} onClick={() => setLang(l)}>
              {l === "zh" ? "中文" : l.toUpperCase()}
            </button>
          ))}
        </div>
        <button className="iconbtn" aria-label="Theme" onClick={() => setTheme(theme === "dark" ? "light" : "dark")}>
          {theme === "dark" ? <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg> : <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z"/></svg>}
        </button>
      </div></header>

      <div className="hero">
        <div>
          <h1 dangerouslySetInnerHTML={{ __html: t.heroTitle }} />
          <p>{t.heroText}</p>
          <div className="cta">
            <a className="btn primary" href="https://github.com/XbibzOfficial777/Shizaki/releases/latest">{t.download}</a>
            <a className="btn" href="https://github.com/XbibzOfficial777/Shizaki">{t.repo}</a>
            <a className="btn" href="https://sociabuzz.com/xbibzofficial/donate">{t.donate}</a>
          </div>
        </div>
        <div className="hero-logo"><div className="logo-wrap"><img src={logo} alt="Shizaki logo" /></div></div>
      </div>

      <div className="layout">
        <aside className={menu ? "open" : ""}>
          <input className="search" type="search" placeholder={t.search} value={query}
            onChange={(e) => setQuery(e.target.value)} />
          <nav>
            {visible.map((s, i) => (
              <a key={s.id} href={`#${s.id}`} className={active === s.id ? "active" : ""}
                onClick={() => setMenu(false)}>
                <span className="nav-num">{String(i + 1).padStart(2, "0")}</span>{s.title[lang]}
              </a>
            ))}
          </nav>
        </aside>
        <main ref={mainRef}>
          {visible.length === 0 && <div className="empty">{t.empty}</div>}
          {visible.map((s) => (
            <section key={s.id} id={s.id}>
              <h2>{s.title[lang]}</h2>
              <div dangerouslySetInnerHTML={{ __html: s.body[lang] }} />
            </section>
          ))}
        </main>
      </div>
      <footer dangerouslySetInnerHTML={{ __html: t.footer }} />
      <button id="topBtn" className={top ? "show" : ""} aria-label="Top"
        onClick={() => scrollTo({ top: 0, behavior: "smooth" })}><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="M12 19V5M5 12l7-7 7 7"/></svg></button>
    </>
  );
}
