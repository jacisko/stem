/* global diagram, document, ResizeObserver, pele, DOMPurify */
// The only way back to the app is the "diagram" message object, injected for this page's origin only.
const post = (m) => diagram.postMessage(JSON.stringify(m));
const box = document.getElementById('d');
const report = () => post({ height: Math.ceil(box.getBoundingClientRect().height) });
new ResizeObserver(report).observe(box);
// Streaming: only complete lines, and a line that doesn't parse yet keeps the last drawing.
// eslint-disable-next-line no-unused-vars -- the app calls draw() through evaluateJavascript.
function draw(source, live) {
  const cut = source.lastIndexOf('\n');
  const code = (live ? (cut === -1 ? '' : source.slice(0, cut)) : source).trim();
  if (!code) return;
  try {
    const { svg } = pele.render(code, {
      idPrefix: 'stem-diagram', maxWidth: box.clientWidth || undefined,
      fontFamily: 'system-ui, sans-serif', fontSize: 14,
      links: false, images: false
    });
    // Pele escapes labels itself; the source is model text, so DOMPurify too.
    box.innerHTML = DOMPurify.sanitize(svg, { USE_PROFILES: { svg: true, svgFilters: true } });
    report();
  } catch (e) {
    if (!live) post({ error: String(e && e.message || e) });
  }
}
