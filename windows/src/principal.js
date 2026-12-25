// Ventana principal: opciones, captura de pantalla y audio, y galería.
const $ = (id) => document.getElementById(id);
ponerIconos();

const FPS = 30;
const elegido = (nombre) => document.querySelector(`input[name="${nombre}"]:checked`).value;

let pantallas = [];
let pantallaId = null;
let ocupado = false; // desde que se pulsa Iniciar hasta que el video queda guardado
let grabadora = null;

// ---------- Opciones (se recuerdan entre usos) ----------

for (const nombre of ['audio', 'calidad']) {
  const guardado = localStorage.getItem(nombre);
  const opcion = document.querySelector(`input[name="${nombre}"][value="${guardado}"]`);
  if (opcion) opcion.checked = true;
  for (const r of document.querySelectorAll(`input[name="${nombre}"]`)) {
    r.addEventListener('change', () => { localStorage.setItem(nombre, r.value); mostrarMicrofono(); });
  }
}
$('microfono').addEventListener('change', () => localStorage.setItem('microfono', $('microfono').value));

const usaMicrofono = () => ['mic', 'ambos'].includes(elegido('audio'));
const usaSistema = () => ['sistema', 'ambos'].includes(elegido('audio'));

function mostrarMicrofono() {
  $('microfono').hidden = !usaMicrofono() || $('microfono').options.length < 2;
}

async function cargarMicrofonos() {
  const equipos = (await navigator.mediaDevices.enumerateDevices()).filter((d) => d.kind === 'audioinput' && d.deviceId !== 'communications');
  $('microfono').replaceChildren(...equipos.map((d, i) => new Option(d.label || `Micrófono ${i + 1}`, d.deviceId)));
  const guardado = localStorage.getItem('microfono');
  if (equipos.some((d) => d.deviceId === guardado)) $('microfono').value = guardado;
  mostrarMicrofono();
}
navigator.mediaDevices.addEventListener('devicechange', cargarMicrofonos);

async function cargarPantallas() {
  pantallas = await app.pedir('pantallas');
  if (!pantallas.some((p) => p.id === pantallaId)) pantallaId = (pantallas.find((p) => p.principal) ?? pantallas[0])?.id;
  // Con una sola pantalla no hay nada que elegir.
  $('zona-pantallas').hidden = pantallas.length < 2;
  $('pantallas').replaceChildren(...pantallas.map((p) => {
    const b = document.createElement('button');
    b.className = 'pantalla';
    b.setAttribute('aria-pressed', p.id === pantallaId);
    if (p.miniatura) {
      const img = new Image();
      img.src = p.miniatura;
      img.alt = '';
      b.append(img);
    }
    b.append(`${p.nombre}${p.principal ? ' (principal)' : ''}`);
    b.addEventListener('click', () => {
      pantallaId = p.id;
      for (const otro of $('pantallas').children) otro.setAttribute('aria-pressed', otro === b);
    });
    return b;
  }));
}

function avisar(texto, error = false) {
  $('aviso').textContent = texto ?? '';
  $('aviso').hidden = !texto;
  $('aviso').classList.toggle('error', error);
}

// ---------- Grabación ----------

/** Tamaño del video: respeta la proporción, no agranda y usa medidas pares (lo exige H.264). */
function medidas(pantalla) {
  const alto = Number(elegido('calidad'));
  // El límite es el lado corto, para que una pantalla vertical conserve su nitidez.
  const escala = alto ? Math.min(1, alto / Math.min(pantalla.ancho, pantalla.alto)) : 1;
  const par = (v) => Math.floor((v * escala) / 2) * 2;
  return { ancho: par(pantalla.ancho), alto: par(pantalla.alto) };
}

function formato(conAudio) {
  const opciones = [];
  for (const perfil of ['avc1.640033', 'avc1.4D0033', 'avc1.42E033']) {
    for (const audio of conAudio ? ['mp4a.40.2', 'opus'] : [null]) opciones.push(`video/mp4;codecs=${[perfil, audio].filter(Boolean).join(',')}`);
  }
  opciones.push(`video/webm;codecs=vp9${conAudio ? ',opus' : ''}`);
  return opciones.find((o) => MediaRecorder.isTypeSupported(o));
}

function explicar(error, paso) {
  if (paso === 'microfono') {
    if (error.name === 'NotFoundError') return 'No se encontró ningún micrófono. Conecta uno o elige otra opción de audio.';
    return 'Windows no deja usar el micrófono. Revisa Configuración > Privacidad > Micrófono, o elige otra opción de audio.';
  }
  if (paso === 'pantalla' && usaSistema()) return `No se pudo grabar la pantalla con el audio de la computadora (${error.message}). Prueba con otra opción de audio.`;
  return `No se pudo iniciar la grabación (${error.message}).`;
}

async function iniciarGrabacion() {
  if (ocupado) return;
  ocupado = true;
  $('grabar').disabled = true;
  avisar(null);
  const pistas = [];
  let contexto = null;
  let paso = 'pantalla';
  const limpiar = () => {
    for (const p of pistas) p.stop();
    contexto?.close();
    grabadora = null;
    ocupado = false;
    $('grabar').disabled = false;
  };
  try {
    const pantalla = pantallas.find((p) => p.id === pantallaId) ?? pantallas[0];
    const { ancho, alto } = medidas(pantalla);
    await app.pedir('preparar', { pantallaId: pantalla.id, audioSistema: usaSistema() });
    const captura = await navigator.mediaDevices.getDisplayMedia({
      video: { width: { max: ancho }, height: { max: alto }, frameRate: { ideal: FPS, max: FPS } },
      audio: usaSistema() ? { echoCancellation: false, noiseSuppression: false, autoGainControl: false } : false,
    });
    pistas.push(...captura.getTracks());
    const fuentes = usaSistema() ? [new MediaStream(captura.getAudioTracks())] : [];
    if (usaMicrofono()) {
      paso = 'microfono';
      const id = $('microfono').value;
      const mic = await navigator.mediaDevices.getUserMedia({ audio: id ? { deviceId: { ideal: id } } : true });
      pistas.push(...mic.getTracks());
      fuentes.push(mic);
    }

    paso = 'grabar';
    const salida = new MediaStream(captura.getVideoTracks());
    if (fuentes.length) {
      // El mezclador entrega sonido continuo aunque la computadora esté en silencio,
      // y así la imagen y el audio no se desfasan.
      contexto = new AudioContext({ sampleRate: 48000 });
      const mezcla = contexto.createMediaStreamDestination();
      for (const f of fuentes) contexto.createMediaStreamSource(f).connect(mezcla);
      salida.addTrack(mezcla.stream.getAudioTracks()[0]);
    }

    const mimeType = formato(fuentes.length > 0);
    const rec = new MediaRecorder(salida, {
      mimeType,
      videoBitsPerSecond: Math.round(Math.min(24e6, Math.max(4e6, ancho * alto * FPS * 0.13))),
      audioBitsPerSecond: 160000,
      videoKeyFrameIntervalDuration: 2000,
    });
    let cola = Promise.resolve();
    let falloAlEscribir = null;
    rec.ondataavailable = ({ data }) => {
      if (!data.size) return;
      cola = cola.then(async () => app.pedir('trozo', await data.arrayBuffer())).catch((e) => {
        falloAlEscribir ??= e;
        if (rec.state !== 'inactive') rec.stop();
      });
    };
    rec.onstart = () => app.enviar('grabacion-estado', 'grabando');
    rec.onresume = rec.onstart;
    rec.onpause = () => app.enviar('grabacion-estado', 'pausada');
    let falloAlGrabar = null;
    rec.onerror = (e) => { falloAlGrabar = e.error; };
    rec.onstop = async () => {
      await cola;
      const r = await app.pedir('grabacion-termina').catch((e) => ({ error: e.message }));
      limpiar();
      const fallo = falloAlEscribir ?? falloAlGrabar;
      if (r.error) avisar(r.error, true);
      else if (fallo) avisar(`La grabación se detuvo antes de tiempo (${fallo.message}). Se guardó lo que había.`, true);
      else avisar('Grabación guardada en Videos\\Grabador.');
      await cargarVideos(r.archivo?.split(/[\\/]/).pop());
    };
    // Por ejemplo, si se desconecta la pantalla que se estaba grabando.
    captura.getVideoTracks()[0].onended = () => { if (rec.state !== 'inactive') rec.stop(); };

    await app.pedir('grabacion-inicia', { extension: mimeType.startsWith('video/mp4') ? 'mp4' : 'webm' });
    grabadora = rec;
    rec.start(1000);
  } catch (error) {
    console.error(error);
    limpiar();
    avisar(explicar(error, paso), true);
  }
}
window.iniciarGrabacion = iniciarGrabacion;
$('grabar').addEventListener('click', iniciarGrabacion);

app.escuchar('orden', (cual) => {
  if (!grabadora || grabadora.state === 'inactive') return;
  if (cual === 'detener') grabadora.stop();
  else if (grabadora.state === 'paused') grabadora.resume();
  else grabadora.pause();
});

app.escuchar('estado', (e) => {
  const texto = e.terminando ? 'Guardando…' : e.grabando ? `● ${e.pausada ? 'En pausa' : 'Grabando'} ${formatoTiempo(e.ms)}` : 'Iniciar grabación';
  $('grabar').querySelector('span').textContent = texto;
});

// ---------- Mis grabaciones ----------

const formatoFecha = new Intl.DateTimeFormat('es', { dateStyle: 'medium', timeStyle: 'short' });
const formatoTamano = (b) => (b < 1048576 ? `${Math.max(1, Math.round(b / 1024))} KB` : `${(b / 1048576).toFixed(1)} MB`);

function ficha(v, nuevo) {
  const li = document.createElement('li');
  if (v.nombre === nuevo) li.className = 'nuevo';
  const ver = document.createElement('button');
  ver.className = 'ver';
  ver.ariaLabel = `Reproducir ${v.nombre}`;
  const mini = document.createElement('video');
  mini.preload = 'metadata';
  mini.muted = true;
  mini.src = `${v.url}#t=0.5`;
  const duracion = document.createElement('span');
  duracion.className = 'duracion';
  mini.onloadedmetadata = () => { duracion.textContent = formatoTiempo(mini.duration * 1000); };
  ver.append(mini, icono('seguir'), duracion);
  ver.addEventListener('click', () => reproducir(v));

  const datos = document.createElement('div');
  datos.className = 'datos';
  const texto = document.createElement('div');
  const peso = document.createElement('div');
  peso.className = 'suave';
  peso.textContent = formatoTamano(v.tamano);
  texto.append(formatoFecha.format(v.fecha), peso);
  const boton = (nombre, titulo, fn) => {
    const b = document.createElement('button');
    b.append(icono(nombre));
    b.title = b.ariaLabel = titulo;
    b.addEventListener('click', fn);
    return b;
  };
  datos.append(
    texto,
    boton('carpeta', 'Mostrar en la carpeta', () => app.pedir('mostrar', v.nombre)),
    boton('eliminar', 'Eliminar', () => eliminar(v, mini)),
  );
  li.append(ver, datos);
  return li;
}

async function cargarVideos(nuevo) {
  const videos = await app.pedir('listar');
  $('vacia').hidden = videos.length > 0;
  $('videos').replaceChildren(...videos.map((v) => ficha(v, nuevo)));
}

function soltarVideo(video) {
  // Windows no deja borrar un archivo mientras un reproductor lo tiene abierto.
  video.removeAttribute('src');
  video.load();
}

function reproducir(v) {
  const video = $('reproductor').querySelector('video');
  video.src = v.url;
  $('titulo').textContent = v.nombre;
  $('reproductor').showModal();
  video.play().catch(() => {});
}
$('reproductor').addEventListener('close', () => soltarVideo($('reproductor').querySelector('video')));

function eliminar(v, mini) {
  $('cual').textContent = v.nombre;
  $('confirmar').returnValue = 'no';
  $('confirmar').showModal();
  $('confirmar').onclose = async () => {
    if ($('confirmar').returnValue !== 'si') return;
    soltarVideo(mini);
    try {
      await app.pedir('eliminar', v.nombre);
    } catch {
      avisar('No se pudo eliminar la grabación. Ciérrala si la tienes abierta en otro programa.', true);
    }
    await cargarVideos();
  };
}
$('carpeta').addEventListener('click', () => app.pedir('abrir-carpeta'));

window.addEventListener('focus', () => { if (!ocupado) cargarPantallas(); });

(async () => {
  await Promise.all([cargarPantallas(), cargarMicrofonos(), cargarVideos()]);
  const cuantas = await app.pedir('recuperar');
  if (cuantas) {
    avisar(cuantas === 1 ? 'Se recuperó una grabación que quedó a medias.' : `Se recuperaron ${cuantas} grabaciones que quedaron a medias.`);
    await cargarVideos();
  }
})();
