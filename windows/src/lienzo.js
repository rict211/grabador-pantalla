// Capa transparente donde se dibuja con el mouse, el lápiz o el dedo y se colocan textos.
const lienzo = document.querySelector('canvas');
const ctx = lienzo.getContext('2d');
let elementos = []; // { tipo: 'trazo', puntos, color, grosor, borrador } o { tipo: 'texto', texto, x, y, color, tamano }
let rehacer = [];
let herramienta = { color: '#F44336', grosor: 6, borrador: false };
let trazo = null;
let movido = null;
let ultimo = null;

const historial = () => app.enviar('historial', { deshacer: elementos.length > 0, rehacer: rehacer.length > 0 });

function ajustar() {
  lienzo.width = Math.round(innerWidth * devicePixelRatio);
  lienzo.height = Math.round(innerHeight * devicePixelRatio);
  pintar();
}

function estiloTrazo(t) {
  ctx.globalCompositeOperation = t.borrador ? 'destination-out' : 'source-over';
  ctx.strokeStyle = t.color;
  ctx.lineWidth = t.borrador ? t.grosor * 3 : t.grosor;
  ctx.lineCap = ctx.lineJoin = 'round';
}

const medio = (a, b) => ({ x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 });

/** Pinta el tramo que termina en el punto i, suavizado entre puntos medios. */
function pintarTramo(p, i) {
  const desde = i > 1 ? medio(p[i - 2], p[i - 1]) : p[0];
  const hasta = medio(p[i - 1], p[i]);
  ctx.beginPath();
  ctx.moveTo(desde.x, desde.y);
  ctx.quadraticCurveTo(p[i - 1].x, p[i - 1].y, hasta.x, hasta.y);
  ctx.stroke();
}

/** Une el último punto medio con el final; con un solo punto deja una marca redonda. */
function pintarFinal(p) {
  const fin = p.at(-1);
  const desde = p.length > 1 ? medio(p.at(-2), fin) : fin;
  ctx.beginPath();
  ctx.moveTo(desde.x, desde.y);
  ctx.lineTo(fin.x, fin.y);
  ctx.stroke();
}

const fuente = (t) => `700 ${t.tamano}px "Segoe UI", system-ui, sans-serif`;
const esClaro = (c) => {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
  return 0.299 * r + 0.587 * g + 0.114 * b > 160;
};

function pintarTexto(t) {
  ctx.globalCompositeOperation = 'source-over';
  ctx.font = fuente(t);
  ctx.lineJoin = 'round';
  // Borde de contraste para que se lea sobre cualquier fondo.
  ctx.strokeStyle = esClaro(t.color) ? '#000' : '#fff';
  ctx.lineWidth = t.tamano / 7;
  ctx.strokeText(t.texto, t.x, t.y);
  ctx.fillStyle = t.color;
  ctx.fillText(t.texto, t.x, t.y);
}

function pintar() {
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.globalCompositeOperation = 'source-over';
  ctx.clearRect(0, 0, lienzo.width, lienzo.height);
  ctx.scale(devicePixelRatio, devicePixelRatio);
  for (const e of elementos) {
    if (e.tipo === 'texto') { pintarTexto(e); continue; }
    estiloTrazo(e);
    for (let i = 1; i < e.puntos.length; i += 1) pintarTramo(e.puntos, i);
    pintarFinal(e.puntos);
  }
}

function agregar(e) {
  elementos.push(e);
  rehacer = [];
  historial();
}

function ancho(t) {
  ctx.font = fuente(t);
  return ctx.measureText(t.texto).width;
}
function contiene(t, p) {
  const m = t.tamano * 0.3;
  return p.x >= t.x - m && p.x <= t.x + ancho(t) + m && p.y >= t.y - t.tamano - m && p.y <= t.y + t.tamano * 0.25 + m;
}
const textoEn = (p) => elementos.findLast((e) => e.tipo === 'texto' && contiene(e, p));

lienzo.addEventListener('pointerdown', (e) => {
  if (e.button !== 0 || trazo || movido) return;
  lienzo.setPointerCapture(e.pointerId);
  const p = { x: e.clientX, y: e.clientY };
  // Sobre un texto se arrastra en lugar de dibujar.
  movido = herramienta.borrador ? null : textoEn(p) ?? null;
  ultimo = p;
  if (movido) return;
  trazo = { tipo: 'trazo', puntos: [p], ...herramienta };
  agregar(trazo);
  estiloTrazo(trazo);
  pintarFinal(trazo.puntos);
});
lienzo.addEventListener('pointermove', (e) => {
  const p = { x: e.clientX, y: e.clientY };
  if (movido) {
    movido.x += p.x - ultimo.x;
    movido.y += p.y - ultimo.y;
    ultimo = p;
    pintar();
  } else if (trazo) {
    const juntos = e.getCoalescedEvents();
    estiloTrazo(trazo);
    for (const c of juntos.length ? juntos : [e]) {
      trazo.puntos.push({ x: c.clientX, y: c.clientY });
      pintarTramo(trazo.puntos, trazo.puntos.length - 1);
    }
  } else {
    lienzo.style.cursor = !herramienta.borrador && textoEn(p) ? 'move' : 'crosshair';
  }
});
function soltar() {
  if (trazo) {
    estiloTrazo(trazo);
    pintarFinal(trazo.puntos);
  }
  trazo = movido = null;
}
lienzo.addEventListener('pointerup', soltar);
lienzo.addEventListener('pointercancel', soltar);

app.escuchar('lienzo', (m) => {
  switch (m.tipo) {
    case 'herramienta':
      herramienta = { color: m.color, grosor: m.grosor, borrador: m.borrador };
      return;
    case 'texto': {
      const t = { tipo: 'texto', texto: m.texto, x: 0, y: innerHeight / 2, color: herramienta.color, tamano: Math.max(32, herramienta.grosor * 3.5) };
      t.x = Math.max(16, (innerWidth - ancho(t)) / 2);
      agregar(t);
      break;
    }
    case 'deshacer':
      if (!elementos.length) return;
      soltar();
      rehacer.push(elementos.pop());
      break;
    case 'rehacer':
      if (!rehacer.length) return;
      elementos.push(rehacer.pop());
      break;
    case 'vaciar':
      soltar();
      elementos = [];
      rehacer = [];
      break;
  }
  pintar();
  historial();
});
addEventListener('resize', ajustar);
ajustar();
