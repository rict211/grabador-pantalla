// Utilidades compartidas por todas las ventanas.
const ICONOS = {
  camara: 'M17,10.5V7c0,-0.55 -0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1v-3.5l4,4v-11l-4,4z',
  pausa: 'M6,19h4V5H6v14zM14,5v14h4V5h-4z',
  seguir: 'M8,5v14l11,-7z',
  detener: 'M6,6h12v12H6z',
  lapiz: 'M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z',
  borrador: 'M16.24,3.56l4.95,4.95c0.78,0.78 0.78,2.05 0,2.83L12,20.53H5.43l-2.62,-2.62c-0.78,-0.78 -0.78,-2.05 0,-2.83L13.41,3.56c0.79,-0.78 2.05,-0.78 2.83,0zM4.22,15.58l3.54,3.53h2.83l3.53,-3.53 -4.95,-4.95 -4.95,4.95z',
  texto: 'M5,4v3h5.5v12h3V7H19V4z',
  deshacer: 'M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z',
  rehacer: 'M18.4,10.6C16.55,8.99 14.15,8 11.5,8c-4.65,0 -8.58,3.03 -9.96,7.22L3.9,16c1.05,-3.19 4.05,-5.5 7.6,-5.5 1.95,0 3.73,0.72 5.12,1.88L13,16h9V7l-3.6,3.6z',
  eliminar: 'M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z',
  carpeta: 'M10,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z',
};

function icono(nombre) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  p.setAttribute('d', ICONOS[nombre]);
  svg.append(p);
  return svg;
}

/** Pone su icono a cada elemento con data-icono. */
function ponerIconos(raiz = document) {
  for (const el of raiz.querySelectorAll('[data-icono]')) el.prepend(icono(el.dataset.icono));
}

function formatoTiempo(ms) {
  const s = Math.floor(ms / 1000);
  const n = (v) => String(v).padStart(2, '0');
  const h = Math.floor(s / 3600);
  return h ? `${h}:${n(Math.floor((s % 3600) / 60))}:${n(s % 60)}` : `${n(Math.floor(s / 60))}:${n(s % 60)}`;
}
