// Prueba completa con la app real: graba, dibuja, escribe, deshace, pausa, guarda y revisa el video.
// Variables: GRABADOR_EXE (probar la app instalada), GRABADOR_AUDIO (nada, mic, sistema, ambos), CAPTURAS (carpeta).
const { _electron } = require('playwright-core');
const { execFileSync } = require('node:child_process');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const windows = process.platform === 'win32';
const audio = process.env.GRABADOR_AUDIO || 'nada';
const capturas = path.resolve(process.env.CAPTURAS || path.join(os.tmpdir(), 'grabador-capturas'));
const videos = fs.mkdtempSync(path.join(os.tmpdir(), 'grabador-videos-'));
const perfil = fs.mkdtempSync(path.join(os.tmpdir(), 'grabador-perfil-'));
const esperar = (ms) => new Promise((ok) => setTimeout(ok, ms));
const paso = (t) => console.log(`ok - ${t}`);

async function hasta(fn, que, ms = 15000) {
  for (const fin = Date.now() + ms; Date.now() < fin; await esperar(100)) {
    const r = await fn();
    if (r) return r;
  }
  throw new Error(`No ocurrió a tiempo: ${que}`);
}

/** Arrastra con el mouse del sistema (no simulado dentro de la app), en píxeles físicos. */
function arrastrarReal(x1, y1, x2, y2) {
  execFileSync('powershell', ['-NoProfile', '-Command', `
    Add-Type -Namespace W -Name M -MemberDefinition '[DllImport("user32.dll")] public static extern void mouse_event(uint f,uint x,uint y,uint d,UIntPtr e);[DllImport("user32.dll")] public static extern bool SetCursorPos(int x,int y);[DllImport("user32.dll")] public static extern bool SetProcessDPIAware();'
    [void][W.M]::SetProcessDPIAware(); [void][W.M]::SetCursorPos(${x1},${y1}); Start-Sleep -m 100; [W.M]::mouse_event(2,0,0,0,[UIntPtr]::Zero)
    1..20 | % { [void][W.M]::SetCursorPos(${x1}+(${x2}-${x1})*$_/20, ${y1}+(${y2}-${y1})*$_/20); Start-Sleep -m 15 }
    [W.M]::mouse_event(4,0,0,0,[UIntPtr]::Zero)`]);
}

(async () => {
  fs.mkdirSync(capturas, { recursive: true });
  const args = [`--user-data-dir=${perfil}`];
  if (!windows) args.push('--no-sandbox', '--use-fake-device-for-media-stream');
  if (!process.env.GRABADOR_EXE) args.unshift(path.join(__dirname, '..'));
  const app = await _electron.launch({ args, executablePath: process.env.GRABADOR_EXE, env: { ...process.env, GRABADOR_CARPETA: videos } });
  app.process().stderr.on('data', (d) => process.env.DETALLE && process.stderr.write(d));
  const ventana = (titulo) => hasta(async () => {
    for (const p of app.windows()) if ((await p.title().catch(() => '')) === titulo) return p;
    return null;
  }, `ventana ${titulo}`);
  // Estado real de una ventana según el proceso principal.
  const estado = (titulo) => app.evaluate(({ BrowserWindow }, t) => {
    const v = BrowserWindow.getAllWindows().find((w) => w.getTitle() === t);
    return v && { visible: v.isVisible(), minimizada: v.isMinimized(), ...v.getBounds() };
  }, titulo);

  try {
    const principal = await ventana('Grabador de Pantalla');
    principal.on('console', (m) => m.type() === 'error' && console.log('  consola:', m.text()));
    await principal.waitForSelector('#vacia:not([hidden])');
    await principal.check(`input[name="audio"][value="${audio}"]`);
    await principal.check('input[name="calidad"][value="720"]');
    await principal.screenshot({ path: path.join(capturas, '1-principal.png') });

    await principal.click('#grabar');
    const bola = await Promise.race([
      ventana('Controles de grabación'),
      principal.waitForSelector('#aviso.error:not([hidden])', { timeout: 20000 }).then(async (e) => { throw new Error(await e.textContent()); }),
    ]);
    const barra = await ventana('Barra de dibujo');
    const lienzo = await ventana('Capa de dibujo');
    await hasta(async () => (await bola.textContent('#tiempo')) >= '00:02', 'el tiempo avanza');
    assert.equal((await estado('Capa de dibujo')).visible, false, 'sin lápiz no hay capa encima de la pantalla');
    paso('graba, y sin lápiz nada tapa la pantalla');

    await bola.click('#lapiz');
    await hasta(async () => (await estado('Capa de dibujo')).visible && (await estado('Barra de dibujo')).visible, 'aparece la capa de dibujo');
    const area = await lienzo.evaluate(() => ({ w: innerWidth, h: innerHeight, dpr: devicePixelRatio }));
    const sitio = await app.evaluate(({ BrowserWindow, screen }) => ({
      capa: BrowserWindow.getAllWindows().find((w) => w.getTitle() === 'Capa de dibujo').getContentBounds(),
      pantalla: screen.getPrimaryDisplay().bounds,
      trabajo: screen.getPrimaryDisplay().workArea,
    }));
    console.log('  pantalla:', JSON.stringify({ ...sitio, area }));
    const y = Math.round(area.h * 0.7);
    const x1 = Math.round(area.w * 0.3);
    const x2 = Math.round(area.w * 0.7);
    await barra.fill('#grosor', '20');
    const dibujar = async (alto) => {
      if (windows) arrastrarReal(...[x1, alto, x2, alto].map((v) => Math.round(v * area.dpr)));
      else {
        await lienzo.mouse.move(x1, alto);
        await lienzo.mouse.down();
        await lienzo.mouse.move(x2, alto, { steps: 20 });
        await lienzo.mouse.up();
      }
    };
    const pixel = (px, py) => lienzo.evaluate(([a, b]) => {
      const c = document.querySelector('canvas');
      return [...c.getContext('2d').getImageData(a * devicePixelRatio, b * devicePixelRatio, 1, 1).data];
    }, [px, py]);
    const centro = Math.round(area.w / 2);

    await dibujar(y);
    await hasta(async () => (await pixel(centro, y))[0] > 200, 'el trazo rojo aparece');
    await dibujar(y + 60);
    await hasta(async () => (await pixel(centro, y + 60))[3] === 255, 'el segundo trazo aparece');
    await barra.click('#deshacer');
    await hasta(async () => (await pixel(centro, y + 60))[3] === 0, 'deshacer quita el último trazo');
    await barra.click('#rehacer');
    await hasta(async () => (await pixel(centro, y + 60))[3] === 255, 'rehacer lo devuelve');
    await barra.click('#deshacer');
    paso(`dibuja${windows ? ' con el mouse real de Windows' : ''}, deshace y rehace`);

    await barra.click('#texto');
    await barra.fill('#escrito', 'Hola, ¿qué tal?');
    await esperar(200);
    await barra.screenshot({ path: path.join(capturas, '2-barra.png') });
    await barra.press('#escrito', 'Enter');
    await hasta(async () => (await estado('Barra de dibujo')).height < 80, 'se cierra el cuadro de texto');
    await lienzo.screenshot({ path: path.join(capturas, '3-lienzo.png') });
    paso('escribe un texto');
    await bola.screenshot({ path: path.join(capturas, '4-bola.png') });
    await esperar(2500);

    await bola.click('#pausa');
    await bola.waitForSelector('body.pausada');
    const enPausa = await bola.textContent('#tiempo');
    await esperar(3000);
    assert.equal(await bola.textContent('#tiempo'), enPausa, 'en pausa el tiempo no avanza');
    await bola.click('#pausa');
    await bola.waitForSelector('body:not(.pausada)');
    paso('pausa y continúa');

    await bola.click('#lapiz');
    await hasta(async () => !(await estado('Capa de dibujo')).visible, 'al apagar el lápiz se quita la capa');
    await bola.click('#bola');
    await hasta(async () => (await estado('Controles de grabación')).height < 100, 'la bola cierra su menú');
    await bola.click('#bola');
    await hasta(async () => (await estado('Controles de grabación')).height > 200, 'la bola abre su menú');
    await esperar(2000);
    const marcado = (await bola.textContent('#tiempo')).split(':').reduce((a, b) => a * 60 + Number(b), 0);
    await bola.click('#detener');

    await principal.waitForSelector('#videos li', { timeout: 30000 });
    assert.match(await principal.textContent('#aviso'), /guardada/);
    assert.equal(app.windows().length, 1, 'se cierran las ventanas flotantes');
    const [archivo] = fs.readdirSync(path.join(videos, 'Grabador'));
    assert.match(archivo, /^Grabacion_.*\.mp4$/);
    fs.copyFileSync(path.join(videos, 'Grabador', archivo), path.join(capturas, 'grabacion.mp4'));
    const donde = (sitio.capa.y - sitio.pantalla.y + y) / sitio.pantalla.height;
    const v = await principal.evaluate(async (alturaTrazo) => {
      const video = document.createElement('video');
      video.src = document.querySelector('#videos video').src.split('#')[0];
      video.muted = true;
      await new Promise((ok, mal) => { video.onloadeddata = ok; video.onerror = () => mal(new Error(video.error.message)); });
      const c = document.createElement('canvas');
      c.width = video.videoWidth;
      c.height = video.videoHeight;
      const g = c.getContext('2d', { willReadFrequently: true });
      const rojos = [];
      const filas = new Set();
      let muestra = null;
      for (let t = 0.5; t < video.duration; t += 0.5) {
        await new Promise((ok) => { video.onseeked = ok; video.currentTime = t; });
        g.drawImage(video, 0, 0);
        const columna = g.getImageData(Math.round(c.width / 2), 0, 1, c.height).data;
        const esRojo = (f) => columna[f * 4] > 180 && columna[f * 4 + 1] < 110 && columna[f * 4 + 2] < 110;
        for (let f = 0; f < c.height; f += 1) if (esRojo(f)) filas.add(f);
        const rojo = esRojo(Math.round(c.height * alturaTrazo));
        rojos.push(rojo);
        // Una miniatura de la mitad del video, para revisarla en el registro si algo falla.
        if (!muestra && t > video.duration / 2) {
          const m = document.createElement('canvas');
          m.width = 320;
          m.height = Math.round((320 * c.height) / c.width);
          m.getContext('2d').drawImage(c, 0, 0, m.width, m.height);
          muestra = m.toDataURL('image/jpeg', 0.6);
        }
      }
      let volumen = null;
      try {
        const d = await new OfflineAudioContext(1, 48000, 48000).decodeAudioData(await (await fetch(video.src)).arrayBuffer());
        volumen = { segundos: d.duration, pico: d.getChannelData(0).reduce((m, x) => Math.max(m, Math.abs(x)), 0) };
      } catch { /* sin pista de audio, o la página no puede leer el archivo */ }
      const f = [...filas];
      return { ancho: c.width, alto: c.height, duracion: video.duration, rojos, volumen, filasRojas: f.length ? [Math.min(...f), Math.max(...f)] : null, muestra };
    }, donde);
    console.log('  video:', JSON.stringify({ archivo, marcado, ...v, muestra: undefined, donde, rojos: v.rojos.map(Number).join('') }));
    if (!v.rojos.includes(true)) console.log('  muestra:', v.muestra);
    assert.equal(v.alto % 2 + v.ancho % 2, 0);
    assert.ok(v.alto <= 720);
    assert.ok(Math.abs(v.duracion - marcado) < 2, `dura ${v.duracion} s y el reloj marcaba ${marcado} s`);
    assert.ok(v.rojos.includes(true), 'el trazo se ve en el video');
    assert.equal(v.rojos[0], false, 'antes de dibujar no hay trazo');
    assert.equal(v.rojos.at(-1), false, 'al apagar el lápiz el trazo desaparece');
    paso('el video dura lo correcto y contiene el dibujo');

    await principal.screenshot({ path: path.join(capturas, '5-galeria.png') });

    // Cerrar la app a mitad de una grabación la guarda.
    await principal.click('#grabar');
    await hasta(async () => (await estado('Controles de grabación'))?.visible, 'segunda grabación');
    await esperar(2500);
    const cierre = app.waitForEvent('close', { timeout: 20000 });
    await app.evaluate(({ BrowserWindow }) => { BrowserWindow.getAllWindows().find((w) => w.getTitle() === 'Grabador de Pantalla').close(); });
    await cierre;
    assert.equal(fs.readdirSync(path.join(videos, 'Grabador')).length, 2);
    paso('cerrar la app durante una grabación la guarda');
  } catch (error) {
    console.error(error);
    app.process().kill();
    process.exit(1);
  }
})();
