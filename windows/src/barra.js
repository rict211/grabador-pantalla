const $ = (id) => document.getElementById(id);
ponerIconos();

const COLORES = [['Rojo', '#F44336'], ['Amarillo', '#FFEB3B'], ['Verde', '#4CAF50'], ['Azul', '#2196F3'], ['Blanco', '#FFFFFF'], ['Negro', '#000000']];
let color = COLORES[0][1];
let borrador = false;

const botones = COLORES.map(([nombre, valor]) => {
  const b = document.createElement('button');
  b.className = 'color';
  b.style.setProperty('--c', valor);
  b.title = b.ariaLabel = nombre;
  b.addEventListener('click', () => { color = valor; borrador = false; herramienta(); });
  $('colores').append(b);
  return b;
});

function herramienta() {
  botones.forEach((b, i) => b.setAttribute('aria-pressed', !borrador && COLORES[i][1] === color));
  $('borrador').setAttribute('aria-pressed', borrador);
  app.enviar('barra', { tipo: 'herramienta', color, borrador, grosor: Number($('grosor').value) });
}
$('borrador').addEventListener('click', () => { borrador = !borrador; herramienta(); });
$('grosor').addEventListener('input', herramienta);
for (const tipo of ['deshacer', 'rehacer', 'vaciar']) $(tipo).addEventListener('click', () => app.enviar('barra', { tipo }));

function cuadro(abierto) {
  if ($('cuadro-texto').hidden === !abierto) return;
  $('cuadro-texto').hidden = !abierto;
  $('escrito').value = '';
  app.enviar('barra', { tipo: 'texto-abierto', abierto });
  if (abierto) $('escrito').focus();
}
$('texto').addEventListener('click', () => cuadro($('cuadro-texto').hidden));
$('cancelar').addEventListener('click', () => cuadro(false));
$('escrito').addEventListener('keydown', (e) => { if (e.key === 'Escape') cuadro(false); });
$('cuadro-texto').addEventListener('submit', (e) => {
  e.preventDefault();
  const texto = $('escrito').value.trim();
  cuadro(false);
  if (!texto) return;
  borrador = false;
  herramienta();
  app.enviar('barra', { tipo: 'texto', texto });
});

app.escuchar('barra', (m) => {
  if (m.tipo === 'cerrar-texto') cuadro(false);
  if (m.tipo === 'historial') {
    $('deshacer').disabled = $('vaciar').disabled = !m.deshacer;
    $('rehacer').disabled = !m.rehacer;
  }
});
herramienta();
