const $ = (id) => document.getElementById(id);
ponerIconos();
$('pausa').append(icono('pausa'));

for (const accion of ['pausa', 'detener', 'lapiz']) $(accion).addEventListener('click', () => app.enviar('bola', accion));

let pausada = false;
app.escuchar('estado', (e) => {
  $('tiempo').textContent = formatoTiempo(e.ms);
  $('bola').classList.toggle('larga', e.ms >= 3600000);
  $('menu').hidden = !e.menuAbierto;
  $('lapiz').setAttribute('aria-pressed', e.lapiz);
  document.body.classList.toggle('pausada', e.pausada);
  if (e.pausada !== pausada) {
    pausada = e.pausada;
    $('pausa').replaceChildren(icono(pausada ? 'seguir' : 'pausa'));
    $('pausa').ariaLabel = pausada ? 'Continuar' : 'Pausar';
    $('pausa').title = `${$('pausa').ariaLabel} (Ctrl+F10)`;
  }
});

// Un clic abre o cierra el menú; arrastrar mueve la bola.
let inicio = null;
let arrastrando = false;
$('bola').addEventListener('pointerdown', (e) => {
  if (e.button !== 0) return;
  $('bola').setPointerCapture(e.pointerId);
  inicio = { x: e.screenX, y: e.screenY };
  arrastrando = false;
  app.enviar('bola', 'arrastre-inicio');
});
$('bola').addEventListener('pointermove', (e) => {
  if (!inicio) return;
  if (!arrastrando && Math.hypot(e.screenX - inicio.x, e.screenY - inicio.y) > 6) arrastrando = true;
  if (arrastrando) app.enviar('bola', 'arrastre');
});
const soltar = (e) => {
  if (!inicio) return;
  inicio = null;
  if (arrastrando) app.enviar('bola', 'arrastre-fin');
  else if (e.type === 'pointerup') app.enviar('bola', 'menu');
};
$('bola').addEventListener('pointerup', soltar);
$('bola').addEventListener('pointercancel', soltar);
