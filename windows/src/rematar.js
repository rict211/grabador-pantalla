// El grabador escribe un MP4 por fragmentos para no perder nada si algo falla.
// Aquí se copia, sin recodificar, a un MP4 normal: con duración y barra de avance
// en cualquier reproductor.
const {
  ALL_FORMATS, Conversion, FilePathSource, FilePathTarget, Input, Mp4OutputFormat, Output,
} = require('mediabunny');

async function rematar(origen, destino) {
  const input = new Input({ source: new FilePathSource(origen), formats: ALL_FORMATS });
  try {
    const output = new Output({ format: new Mp4OutputFormat({ fastStart: false }), target: new FilePathTarget(destino) });
    const conversion = await Conversion.init({ input, output, showWarnings: false });
    if (!conversion.isValid || conversion.discardedTracks.length) {
      throw new Error(`pistas no compatibles: ${conversion.discardedTracks.map((t) => t.reason).join(', ')}`);
    }
    await conversion.execute();
  } finally {
    input.dispose();
  }
}

module.exports = { rematar };
