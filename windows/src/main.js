// Proceso principal: ventanas, archivos y estado de la grabación.
const { app, BrowserWindow, desktopCapturer, dialog, globalShortcut, ipcMain, screen, session, shell } = require('electron');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { rematar } = require('./rematar');

// Medidas de las ventanas flotantes, en píxeles independientes de la escala.
const BOLA = { ancho: 68, cerrada: 68, abierta: 216 };
const BARRA = { ancho: 616, normal: 60, conTexto: 116 };

const ATAJOS = {
  'Control+F9': () => (grabacion ? detener() : pedirInicio()),
  'Control+F10': () => orden('pausa'),
  'Control+F11': () => alternarLapiz(),
  'Control+F12': () => { if (lapiz) enviar(lienzo, 'lienzo', { tipo: 'deshacer' }); },
};

const carpetaVideos = () => path.join(process.env.GRABADOR_CARPETA || app.getPath('videos'), 'Grabador');
const carpetaParciales = () => path.join(app.getPath('userData'), 'parciales');

let principal = null;
let bola = null;
let barra = null;
let lienzo = null;
let pendiente = null; // { pantalla, audio }: lo que se va a grabar
let grabacion = null; // { archivo, pantalla, acumulado, desde, pausada, terminando }
let lapiz = false;
let menuAbierto = true;
let arrastre = null;
let reloj = null;
let salirAlTerminar = false;

const enviar = (ventana, canal, datos) => {
  if (ventana && !ventana.isDestroyed()) ventana.webContents.send(canal, datos);
};

// Desde Windows 10 2004 se puede ocultar una ventana de la grabación. En versiones
// anteriores saldría un cuadro negro, así que ahí se deja visible en el video.
const puedeOcultarse = () =>
  process.platform === 'win32' && Number(os.release().split('.')[2]) >= 19041;

const preferenciasWeb = () => ({
  preload: path.join(__dirname, 'preload.js'),
  backgroundThrottling: false,
  autoplayPolicy: 'no-user-gesture-required',
});

function protegerNavegacion(ventana) {
  ventana.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  ventana.webContents.on('will-navigate', (e) => e.preventDefault());
}

function crearPrincipal() {
  principal = new BrowserWindow({
    width: 940,
    height: 720,
    minWidth: 760,
    minHeight: 560,
    title: 'Grabador de Pantalla',
    autoHideMenuBar: true,
    backgroundColor: '#f6f4f3',
    icon: path.join(__dirname, 'icono.png'),
    webPreferences: preferenciasWeb(),
  });
  principal.removeMenu();
  protegerNavegacion(principal);
  principal.loadFile(path.join(__dirname, 'principal.html'));
  principal.on('close', (e) => {
    // Cerrar durante una grabación la guarda antes de salir.
    if (grabacion) {
      e.preventDefault();
      salirAlTerminar = true;
      detener();
    }
  });
  principal.on('closed', () => {
    principal = null;
    app.quit();
  });
}

function crearFlotante(archivo, limites, { ocultar }) {
  const ventana = new BrowserWindow({
    ...limites,
    show: false,
    frame: false,
    transparent: true,
    resizable: false,
    maximizable: false,
    minimizable: false,
    fullscreenable: false,
    skipTaskbar: true,
    hasShadow: false,
    thickFrame: false,
    // Sin foco: al tocarla no le quita el teclado a la app que se está grabando.
    focusable: false,
    webPreferences: preferenciasWeb(),
  });
  ventana.setAlwaysOnTop(true, 'screen-saver');
  if (ocultar && puedeOcultarse()) ventana.setContentProtection(true);
  protegerNavegacion(ventana);
  ventana.loadFile(path.join(__dirname, archivo));
  return ventana;
}

const lista = (ventana) =>
  new Promise((ok) => {
    if (!ventana.webContents.isLoading()) ok();
    else ventana.webContents.once('did-finish-load', ok);
  });

async function mostrarFlotantes(pantalla) {
  const b = pantalla.bounds;
  menuAbierto = true;
  lienzo = crearFlotante('lienzo.html', b, { ocultar: false });
  barra = crearFlotante('barra.html', {
    x: Math.round(b.x + (b.width - BARRA.ancho) / 2), y: b.y + 24, width: BARRA.ancho, height: BARRA.normal,
  }, { ocultar: true });
  bola = crearFlotante('bola.html', {
    x: b.x + 8, y: b.y + Math.round(b.height / 4), width: BOLA.ancho, height: BOLA.abierta,
  }, { ocultar: true });
  await Promise.all([lista(lienzo), lista(barra), lista(bola)]);
  if (bola && !bola.isDestroyed()) bola.showInactive();
}

function cerrarFlotantes() {
  for (const v of [lienzo, barra, bola]) if (v && !v.isDestroyed()) v.destroy();
  lienzo = barra = bola = null;
  lapiz = false;
  arrastre = null;
}

const transcurrido = () =>
  grabacion ? grabacion.acumulado + (grabacion.desde ? Date.now() - grabacion.desde : 0) : 0;

function emitirEstado() {
  const estado = {
    grabando: !!grabacion,
    pausada: !!grabacion?.pausada,
    terminando: !!grabacion?.terminando,
    ms: transcurrido(),
    lapiz,
    menuAbierto,
  };
  enviar(bola, 'estado', estado);
  enviar(principal, 'estado', estado);
}

function orden(cual) {
  if (grabacion && !grabacion.terminando) enviar(principal, 'orden', cual);
}

function detener() {
  if (!grabacion || grabacion.terminando) return;
  orden('detener');
  grabacion.terminando = true;
  emitirEstado();
}

function pedirInicio() {
  // Capturar la pantalla exige un gesto del usuario; el atajo de teclado lo es.
  principal?.webContents.executeJavaScript('window.iniciarGrabacion()', true).catch(() => {});
}

function alternarLapiz() {
  if (!grabacion || grabacion.terminando || !lienzo || !bola) return;
  lapiz = !lapiz;
  if (lapiz) {
    lienzo.showInactive();
    barra.showInactive();
    // La barra y la bola quedan por encima de la capa de dibujo.
    barra.moveTop();
    bola.moveTop();
  } else {
    // Sin lápiz la capa desaparece y la app de abajo recibe todos los clics.
    enviar(lienzo, 'lienzo', { tipo: 'vaciar' });
    lienzo.hide();
    enviar(barra, 'barra', { tipo: 'cerrar-texto' });
    barra.hide();
  }
  emitirEstado();
}

// ---------- Bola flotante ----------

function moverBola(x, y) {
  if (!bola || bola.isDestroyed()) return;
  const b = grabacion.pantalla.bounds;
  const alto = menuAbierto ? BOLA.abierta : BOLA.cerrada;
  bola.setBounds({
    x: Math.round(Math.min(Math.max(x, b.x), b.x + b.width - BOLA.ancho)),
    y: Math.round(Math.min(Math.max(y, b.y), b.y + b.height - alto)),
    width: BOLA.ancho,
    height: alto,
  });
}

function pegarAlBorde() {
  const b = grabacion.pantalla.bounds;
  const { x: inicio, y } = bola.getBounds();
  const izquierda = inicio + BOLA.ancho / 2 < b.x + b.width / 2;
  const fin = izquierda ? b.x + 8 : b.x + b.width - BOLA.ancho - 8;
  let paso = 0;
  const animar = () => {
    if (!grabacion || arrastre) return;
    paso += 1;
    const t = 1 - (1 - paso / 12) ** 2;
    moverBola(inicio + (fin - inicio) * t, y);
    if (paso < 12) setTimeout(animar, 16);
  };
  animar();
}

ipcMain.on('bola', (_e, accion) => {
  if (!grabacion || !bola) return;
  switch (accion) {
    case 'pausa': orden('pausa'); break;
    case 'detener': detener(); break;
    case 'lapiz': alternarLapiz(); break;
    case 'menu': {
      menuAbierto = !menuAbierto;
      const { x, y } = bola.getBounds();
      moverBola(x, y);
      emitirEstado();
      break;
    }
    case 'arrastre-inicio': {
      const { x, y } = bola.getBounds();
      arrastre = { x, y, cursor: screen.getCursorScreenPoint() };
      break;
    }
    case 'arrastre': {
      if (!arrastre) break;
      const c = screen.getCursorScreenPoint();
      moverBola(arrastre.x + c.x - arrastre.cursor.x, arrastre.y + c.y - arrastre.cursor.y);
      break;
    }
    case 'arrastre-fin':
      arrastre = null;
      pegarAlBorde();
      break;
  }
});

// ---------- Barra de dibujo y lienzo ----------

ipcMain.on('barra', (_e, mensaje) => {
  if (mensaje.tipo === 'texto-abierto') {
    const { x, y } = barra.getBounds();
    barra.setBounds({ x, y, width: BARRA.ancho, height: mensaje.abierto ? BARRA.conTexto : BARRA.normal });
    // Solo toma el teclado mientras se escribe un texto.
    barra.setFocusable(mensaje.abierto);
    barra.setAlwaysOnTop(true, 'screen-saver');
    if (mensaje.abierto) barra.focus();
    else barra.blur();
    return;
  }
  enviar(lienzo, 'lienzo', mensaje);
});
ipcMain.on('historial', (_e, h) => enviar(barra, 'barra', { tipo: 'historial', ...h }));

// ---------- Grabación ----------

ipcMain.handle('pantallas', async () => {
  const pantallas = screen.getAllDisplays();
  const fuentes = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: 400, height: 250 } });
  const principalId = screen.getPrimaryDisplay().id;
  return pantallas.map((p, i) => {
    const fuente = fuenteDe(p, i, fuentes);
    return {
      id: p.id,
      nombre: pantallas.length === 1 ? 'Pantalla completa' : `Pantalla ${i + 1}`,
      principal: p.id === principalId,
      ancho: Math.round(p.bounds.width * p.scaleFactor),
      alto: Math.round(p.bounds.height * p.scaleFactor),
      miniatura: fuente && !fuente.thumbnail.isEmpty() ? fuente.thumbnail.toDataURL() : null,
    };
  });
});

const fuenteDe = (pantalla, indice, fuentes) =>
  fuentes.find((f) => f.display_id === String(pantalla.id)) || fuentes[indice];

ipcMain.handle('preparar', (_e, { pantallaId, audioSistema }) => {
  const pantallas = screen.getAllDisplays();
  const indice = Math.max(0, pantallas.findIndex((p) => p.id === pantallaId));
  pendiente = { pantalla: pantallas[indice], indice, audioSistema };
});

ipcMain.handle('grabacion-inicia', async (_e, { extension }) => {
  if (grabacion) throw new Error('Ya hay una grabación en curso');
  await fs.promises.mkdir(carpetaParciales(), { recursive: true });
  const d = new Date();
  const n = (v) => String(v).padStart(2, '0');
  const nombre = `Grabacion_${d.getFullYear()}-${n(d.getMonth() + 1)}-${n(d.getDate())}_${n(d.getHours())}-${n(d.getMinutes())}-${n(d.getSeconds())}`;
  const archivo = path.join(carpetaParciales(), `${nombre}.${extension}`);
  const salida = await fs.promises.open(archivo, 'w');
  grabacion = { archivo, salida, pantalla: pendiente.pantalla, acumulado: 0, desde: 0, pausada: false, terminando: false };
  await mostrarFlotantes(grabacion.pantalla);
  principal?.minimize();
  reloj = setInterval(emitirEstado, 300);
  emitirEstado();
});

ipcMain.handle('trozo', (_e, datos) => grabacion.salida.appendFile(Buffer.from(datos)));

ipcMain.on('grabacion-estado', (_e, cual) => {
  if (!grabacion) return;
  if (cual === 'pausada') {
    grabacion.acumulado = transcurrido();
    grabacion.desde = 0;
    grabacion.pausada = true;
  } else {
    grabacion.desde = Date.now();
    grabacion.pausada = false;
  }
  emitirEstado();
});

ipcMain.handle('grabacion-termina', async () => {
  const g = grabacion;
  g.acumulado = transcurrido();
  g.desde = 0;
  g.terminando = true;
  clearInterval(reloj);
  cerrarFlotantes();
  if (principal && !salirAlTerminar) {
    principal.restore();
    principal.focus();
  }
  let resultado;
  try {
    await g.salida.close();
    resultado = { archivo: await guardar(g.archivo) };
  } catch (error) {
    console.error('No se pudo guardar la grabación:', error);
    resultado = { error: `No se pudo guardar el video (${error.message}). Se volverá a intentar al abrir la app.` };
  }
  grabacion = null;
  emitirEstado();
  if (salirAlTerminar) principal?.close();
  return resultado;
});

/** Convierte el archivo parcial en un MP4 normal dentro de Videos\Grabador. */
async function guardar(parcial) {
  if ((await fs.promises.stat(parcial)).size === 0) {
    await fs.promises.rm(parcial);
    throw new Error('la grabación quedó vacía');
  }
  await fs.promises.mkdir(carpetaVideos(), { recursive: true });
  const nombre = path.basename(parcial, path.extname(parcial));
  let destino = path.join(carpetaVideos(), `${nombre}.mp4`);
  try {
    await rematar(parcial, destino);
  } catch (error) {
    // El archivo parcial ya se puede reproducir: se guarda tal cual antes que perderlo.
    console.error('No se pudo ordenar el video, se guarda sin convertir:', error);
    await fs.promises.rm(destino, { force: true });
    destino = path.join(carpetaVideos(), path.basename(parcial));
    await fs.promises.copyFile(parcial, destino);
  }
  await fs.promises.rm(parcial, { force: true });
  return destino;
}

/** Recupera grabaciones que quedaron a medias si la app o la computadora se cerró de golpe. */
async function recuperar() {
  const restos = await fs.promises.readdir(carpetaParciales()).catch(() => []);
  let cuantas = 0;
  for (const resto of restos) {
    await guardar(path.join(carpetaParciales(), resto)).then(() => { cuantas += 1; }, (e) => console.error(e));
  }
  return cuantas;
}
let recuperacion = null;
ipcMain.handle('recuperar', () => (recuperacion ??= recuperar()));

// ---------- Mis grabaciones ----------

ipcMain.handle('listar', async () => {
  const nombres = await fs.promises.readdir(carpetaVideos()).catch(() => []);
  const videos = [];
  for (const nombre of nombres.filter((n) => /\.(mp4|webm)$/i.test(n))) {
    const ruta = path.join(carpetaVideos(), nombre);
    const s = await fs.promises.stat(ruta).catch(() => null);
    if (s) videos.push({ nombre, tamano: s.size, fecha: s.mtimeMs, url: require('node:url').pathToFileURL(ruta).href });
  }
  return videos.sort((a, b) => b.fecha - a.fecha);
});
// Solo se aceptan nombres sueltos, nunca rutas fuera de la carpeta de grabaciones.
const rutaDe = (nombre) => path.join(carpetaVideos(), path.basename(nombre));
ipcMain.handle('eliminar', (_e, nombre) => shell.trashItem(rutaDe(nombre)));
ipcMain.handle('mostrar', (_e, nombre) => shell.showItemInFolder(rutaDe(nombre)));
ipcMain.handle('abrir-carpeta', async () => {
  await fs.promises.mkdir(carpetaVideos(), { recursive: true });
  await shell.openPath(carpetaVideos());
});

// ---------- Arranque ----------

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (!principal || grabacion) return;
    if (principal.isMinimized()) principal.restore();
    principal.focus();
  });
  app.whenReady().then(() => {
    app.setAppUserModelId('com.grabador.pantalla');
    const permitidos = new Set(['media', 'display-capture']);
    session.defaultSession.setPermissionRequestHandler((_w, permiso, ok) => ok(permitidos.has(permiso)));
    session.defaultSession.setPermissionCheckHandler((_w, permiso) => permitidos.has(permiso));
    session.defaultSession.setDisplayMediaRequestHandler(async (_pedido, responder) => {
      try {
        const fuentes = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: 0, height: 0 } });
        const video = fuenteDe(pendiente.pantalla, pendiente.indice, fuentes);
        responder(pendiente.audioSistema ? { video, audio: 'loopback' } : { video });
      } catch (error) {
        console.error(error);
        responder(null);
      }
    });
    for (const [tecla, accion] of Object.entries(ATAJOS)) {
      if (!globalShortcut.register(tecla, accion)) console.warn(`Atajo ocupado por otra app: ${tecla}`);
    }
    crearPrincipal();
  }).catch((error) => {
    dialog.showErrorBox('Grabador de Pantalla', String(error));
    app.quit();
  });
  app.on('window-all-closed', () => app.quit());
}
