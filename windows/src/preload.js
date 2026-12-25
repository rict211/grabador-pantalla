const { contextBridge, ipcRenderer } = require('electron');

const invocables = ['pantallas', 'preparar', 'grabacion-inicia', 'trozo', 'grabacion-termina', 'recuperar', 'listar', 'eliminar', 'mostrar', 'abrir-carpeta'];
const enviables = ['bola', 'barra', 'historial', 'grabacion-estado'];
const escuchables = ['estado', 'orden', 'lienzo', 'barra'];

const exigir = (lista, canal) => {
  if (!lista.includes(canal)) throw new Error(`Canal desconocido: ${canal}`);
};

contextBridge.exposeInMainWorld('app', {
  pedir: (canal, datos) => { exigir(invocables, canal); return ipcRenderer.invoke(canal, datos); },
  enviar: (canal, datos) => { exigir(enviables, canal); ipcRenderer.send(canal, datos); },
  escuchar: (canal, fn) => { exigir(escuchables, canal); ipcRenderer.on(canal, (_e, datos) => fn(datos)); },
});
