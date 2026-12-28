'use strict';
const $ = s => document.querySelector(s);
const sala = $('#sala'), visor = $('#visor'), cuadro = $('#cuadro');

// Todo se crea con textContent: el nombre de un archivo nunca se interpreta como código
function el(etiqueta, props = {}, ...hijos) {
  const e = document.createElement(etiqueta);
  for (const [k, v] of Object.entries(props)) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (k in e && k !== 'list' && k !== 'width') e[k] = v;
    else e.setAttribute(k, v === true ? '' : v);
  }
  e.append(...hijos.flat().filter(h => h != null && h !== false));
  return e;
}
const TRAZOS = {
  lupa: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14ZM16 16l5 5', bajar: 'M12 4v11m-5-5 5 5 5-5M5 20h14', subir: 'M12 16V5M7 10l5-5 5 5M5 20h14',
  mas: 'M12 5v14M5 12h14', cerrar: 'M6 6l12 12M18 6 6 18', si: 'M5 12l5 5 9-10', ir: 'M9 5l7 7-7 7', volver: 'M15 5l-7 7 7 7',
  filas: 'M4 6h16M4 12h16M4 18h16', cuadros: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z', luna: 'M20 14A8.5 8.5 0 0 1 10 4a8.5 8.5 0 1 0 10 10Z',
  sol: 'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8ZM12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.4 1.4M17.6 17.6 19 19M19 5l-1.4 1.4M6.4 17.6 5 19', borrar: 'M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13', lapiz: 'M4 20l1-5L16 4l4 4L9 19z',
};
const NS = 'http://www.w3.org/2000/svg';
function svg(vb, clase, partes) {
  const s = document.createElementNS(NS, 'svg');
  s.setAttribute('viewBox', vb); s.setAttribute('class', clase); s.setAttribute('aria-hidden', 'true');
  for (const [n, a, t] of partes) { const p = document.createElementNS(NS, n); for (const k in a) p.setAttribute(k, a[k]); if (t) p.textContent = t; s.append(p); }
  return s;
}
const ico = n => svg('0 0 24 24', 'i', [['path', { d: TRAZOS[n] }]]);
const color = k => `var(--${k === 'texto' ? 'texto-k' : k})`;
const extension = n => { const p = n.lastIndexOf('.'); return p > 0 ? n.slice(p + 1, p + 5).toUpperCase() : ''; };
function dibujo(k, nombre, clase = 'tipo') {
  const c = `fill:${color(k)}`;
  if (k === 'carpeta') return svg('0 0 64 52', clase, [
    ['path', { d: 'M4 8q0-4 4-4h15l6 6h27q4 0 4 4v8H4z', style: c + ';opacity:.55' }], ['path', { d: 'M4 18h56v26q0 4-4 4H8q-4 0-4-4z', style: c }]]);
  return svg('0 0 52 64', clase, [
    ['path', { d: 'M4 6q0-4 4-4h26l14 14v42q0 4-4 4H8q-4 0-4-4z', style: c }], ['path', { d: 'M34 2v10q0 4 4 4h10z', style: 'fill:#fff;opacity:.45' }],
    ['text', { x: 26, y: 46, 'text-anchor': 'middle', style: 'fill:var(--noche);font:700 14px var(--rotulo)' }, extension(nombre) || '?']]);
}

// ---------------------------------------------------------------- utilidades
const cod = r => r.split('/').map(encodeURIComponent).join('/');
const tam = b => { const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; while (b >= 1024 && i < 4) { b /= 1024; i++; } return (i ? b.toFixed(1).replace('.', ',') : b) + ' ' + u[i]; };
const fecha = m => new Date(m).toLocaleDateString('es', { day: 'numeric', month: 'short', year: 'numeric' });
const cuantos = (n, uno, varios) => n === 1 ? `1 ${uno}` : `${n} ${varios}`;
const mini = (r, m, g) => `/mini${cod(r)}?v=${m || 0}${g ? '&g=1' : ''}`;
const junta = (d, n) => (d === '/' ? '' : d) + '/' + n;
const guardado = { lee(k, d) { try { return localStorage.getItem(k) ?? d; } catch { return d; } }, pon(k, v) { try { localStorage.setItem(k, v); } catch { /* modo privado */ } } };

let quitaAviso;
function aviso(t) { const a = $('#aviso'); a.textContent = t; a.classList.add('ver'); clearTimeout(quitaAviso); quitaAviso = setTimeout(() => a.classList.remove('ver'), 4000); }

async function api(ruta, metodo = 'GET', cuerpo) {
  let r;
  try { r = await fetch(ruta, { method: metodo, body: cuerpo, headers: metodo === 'GET' ? {} : { 'X-Vitrina': '1' } }); }
  catch { throw new Error('El teléfono no responde. ¿Sigue encendida la web en Vitrina?'); }
  const j = await r.json().catch(() => ({}));
  if (!r.ok) { const e = new Error(j.error || 'Algo falló'); e.codigo = r.status; if (r.status === 401) entrada(); throw e; }
  return j;
}
const params = o => new URLSearchParams(o).toString();

// ---------------------------------------------------------------- tema
function tema(t) {
  document.documentElement.dataset.tema = t;
  $('#tema').replaceChildren(ico(t === 'claro' ? 'luna' : 'sol'));
}
tema(guardado.lee('tema', matchMedia('(prefers-color-scheme: light)').matches ? 'claro' : 'oscuro'));
$('#tema').onclick = () => { const t = document.documentElement.dataset.tema === 'claro' ? 'oscuro' : 'claro'; tema(t); guardado.pon('tema', t); };

// ---------------------------------------------------------------- estado
let aqui = '/', datos = [], vistos = [], nivel = 0, elegidos = new Set(), equipo = '', turno = 0;
let modo = guardado.lee('modo', 'cuadros'), orden = guardado.lee('orden', 'nombre');

function entrada() {
  $('#alto').hidden = true; $('#barra').hidden = true;
  if (visor.open) visor.close();
  const fallo = el('p', { className: 'fallo', role: 'alert' });
  const campo = el('input', { className: 'campo', id: 'clave', type: 'password', autocomplete: 'current-password', autocapitalize: 'none', spellcheck: false, required: true });
  sala.replaceChildren(el('div', { className: 'puerta' },
    el('span', { className: 'caja' }, el('span', { className: 'foco' }), dibujo('carpeta', '', 'figura')),
    el('form', { onsubmit: async e => {
      e.preventDefault(); fallo.textContent = '';
      try { await api('/api/entrar', 'POST', campo.value); $('#alto').hidden = false; ir(); }
      catch (x) { fallo.textContent = x.message; campo.select(); }
    } },
    el('h1', {}, 'Vitrina'), el('p', { className: 'bajo' }, `La clave está en la app Vitrina del ${equipo || 'teléfono'}.`),
    el('label', { htmlFor: 'clave', hidden: true }, 'Clave'), campo, el('button', { className: 'boton luz' }, 'Entrar'), fallo)));
  campo.setAttribute('aria-label', 'Clave'); campo.placeholder = 'Clave'; campo.focus();
}

function migas() {
  const p = aqui.split('/').filter(Boolean); let r = '';
  $('#migas').replaceChildren(...p.map((n, i) => { r += '/' + n; return el('a', { href: '#' + cod(r), 'aria-current': i === p.length - 1 && 'page' }, n); }));
  $('#migas').scrollLeft = 1e6;
  document.title = (p.at(-1) ? p.at(-1) + ' · ' : '') + 'Vitrina';
}

async function ir() {
  const mio = ++turno;
  try { aqui = decodeURIComponent(location.hash.slice(1)) || '/'; } catch { aqui = '/'; }
  elegidos.clear(); barra(); migas();
  try {
    const j = await api('/api/lista?' + params({ ruta: aqui }));
    if (mio !== turno) return;
    datos = j.items; nivel = j.nivel || 0;
    j.raiz ? portada() : carpeta();
    scrollTo(0, 0);
  } catch (e) {
    if (mio !== turno || e.codigo === 401) return;
    sala.replaceChildren(el('div', { className: 'vacio' }, el('h2', {}, e.message), el('a', { className: 'boton', href: '#/', onclick: () => aqui === '/' && ir() }, aqui === '/' ? 'Reintentar' : 'Ir al principio')));
  }
}

// ---------------------------------------------------------------- portada
function portada() {
  nivel = 0; vistos = datos.filter(d => !d.d);
  if (!datos.length) return sala.replaceChildren(el('div', { className: 'vacio' }, el('h2', {}, 'Aún no hay nada en la vitrina'), 'Añade archivos o carpetas desde la app del teléfono y recarga.'));
  sala.replaceChildren(
    el('h1', {}, equipo), el('p', { className: 'bajo' }, cuantos(datos.length, 'cosa compartida', 'cosas compartidas') + ' contigo'),
    el('ul', { className: 'vitrinas' }, datos.map(d => el('li', {},
      el('a', { className: 'vitrina', href: d.d ? '#' + cod('/' + d.n) : '/f' + cod('/' + d.n), onclick: e => { if (!d.d && !e.ctrlKey && !e.metaKey) { e.preventDefault(); ver(d); } } },
        el('span', { className: 'caja' }, el('span', { className: 'foco' }), piezas(d)),
        el('span', { className: 'placa' }, el('span', {}, el('b', {}, d.n), el('small', {}, d.d ? cuantos(d.cuantos, 'elemento', 'elementos') + (d.nivel ? ' · puedes subir' : '') : tam(d.t))), ico('ir')))))));
}
function piezas(d) {
  if (!d.fotos.length) return dibujo(d.k, d.n, 'figura');
  return d.fotos.map((r, i) => el('img', { className: 'pieza p' + i, src: mini(r, d.m), alt: '', onerror() { d.fotos.length === 1 ? this.replaceWith(dibujo(d.k, d.n, 'figura')) : this.remove(); } }));
}

// ---------------------------------------------------------------- carpeta
const ORDENES = { nombre: ['Nombre', (a, b) => a.n.localeCompare(b.n, 'es', { numeric: true, sensitivity: 'base' })], nuevo: ['Más nuevos', (a, b) => b.m - a.m], viejo: ['Más antiguos', (a, b) => a.m - b.m], grande: ['Más grandes', (a, b) => b.t - a.t] };
let lista, resumen, reloj, vigia;

function carpeta() {
  if (!ORDENES[orden]) orden = 'nombre';
  const filtro = el('input', { type: 'search', placeholder: 'Buscar aquí y dentro', 'aria-label': 'Buscar aquí y dentro', oninput() { clearTimeout(reloj); reloj = setTimeout(() => buscar(this.value.trim()), 250); } });
  const cambia = el('button', { className: 'boton solo', type: 'button', onclick() { modo = modo === 'filas' ? 'cuadros' : 'filas'; guardado.pon('modo', modo); pinta(); } });
  const elige = el('input', { type: 'file', multiple: true, hidden: true, onchange() { subir([...this.files]); this.value = ''; } });
  resumen = el('p', { className: 'bajo' }); lista = el('ul', { className: 'cosas' }); lista.cambia = cambia;
  sala.replaceChildren(
    el('h1', {}, aqui.split('/').pop()), resumen,
    el('div', { className: 'mandos' }, el('label', { className: 'busca' }, ico('lupa'), filtro),
      el('select', { className: 'boton', 'aria-label': 'Ordenar', onchange() { orden = this.value; guardado.pon('orden', orden); pinta(); } }, Object.entries(ORDENES).map(([k, [t]]) => el('option', { value: k, selected: k === orden }, t))),
      cambia,
      datos.length > 0 && el('a', { className: 'boton', href: '/zip' + cod(aqui), title: 'Bajar la carpeta entera en un ZIP', 'aria-label': 'Bajar todo' }, ico('bajar'), el('span', { className: 'esconde' }, 'Bajar todo')),
      nivel > 0 && el('button', { className: 'boton', type: 'button', onclick: crear, title: 'Carpeta nueva', 'aria-label': 'Carpeta nueva' }, ico('mas'), el('span', { className: 'esconde' }, 'Carpeta')),
      nivel > 0 && el('button', { className: 'boton luz', type: 'button', onclick: () => elige.click() }, ico('subir'), 'Subir'), elige),
    lista);
  vistos = datos; pinta();
}

async function buscar(q) {
  const mio = turno;
  if (!q) { vistos = datos; return pinta(); }
  try { const j = await api('/api/buscar?' + params({ ruta: aqui, q })); if (mio === turno && sala.querySelector('.busca input')?.value.trim() === q) { vistos = j.items; pinta(q); } }
  catch (e) { aviso(e.message); }
}
const rutaDe = d => junta(d.en || aqui, d.n);

function pinta(q) {
  const cmp = ORDENES[orden][1];
  vistos = [...vistos].sort((a, b) => b.d - a.d || cmp(a, b));
  const nc = vistos.filter(d => d.d).length, na = vistos.length - nc, peso = vistos.reduce((s, d) => s + d.t, 0);
  resumen.textContent = q ? cuantos(vistos.length, 'resultado', 'resultados') + (vistos.length >= 300 ? ' (los primeros)' : '') + ` para «${q}»`
    : [nc && cuantos(nc, 'carpeta', 'carpetas'), na && cuantos(na, 'archivo', 'archivos') + ', ' + tam(peso)].filter(Boolean).join(' · ');
  lista.classList.toggle('fila', modo === 'filas');
  lista.cambia.replaceChildren(ico(modo === 'filas' ? 'cuadros' : 'filas'));
  lista.cambia.setAttribute('aria-label', modo === 'filas' ? 'Ver en cuadros' : 'Ver en lista'); lista.cambia.title = lista.cambia.getAttribute('aria-label');
  vigia?.disconnect(); lista.replaceChildren(); sala.querySelector('.vacio')?.remove();
  if (!vistos.length) { lista.after(el('div', { className: 'vacio' }, el('h2', {}, q ? 'Nada con ese nombre' : 'Carpeta vacía'), !q && nivel > 0 && 'Arrastra archivos aquí para subirlos.')); return; }
  // De 120 en 120: así una carpeta con miles de fotos abre al momento
  let i = 0;
  const mas = () => {
    lista.append(...vistos.slice(i, i += 120).map(cosa)); vigia?.disconnect();
    if (i < vistos.length) { vigia = new IntersectionObserver(e => e.some(x => x.isIntersecting) && mas(), { rootMargin: '900px' }); vigia.observe(lista.lastElementChild); }
  };
  mas();
}

function cosa(d) {
  const r = rutaDe(d), cara = el('span', { className: 'cara' });
  if (['imagen', 'video', 'audio', 'pdf'].includes(d.k)) cara.append(el('img', { loading: 'lazy', src: mini(r, d.m), alt: '', onerror() { this.replaceWith(dibujo(d.k, d.n)); } }));
  else cara.append(dibujo(d.k, d.n));
  const li = el('li', { className: 'cosa' + (elegidos.has(r) ? ' si' : '') },
    el('a', { className: 'abre', href: d.d ? '#' + cod(r) : '/f' + cod(r), onclick(e) {
      if (elegidos.size && !e.ctrlKey && !e.metaKey) { e.preventDefault(); caja.click(); return; }
      if (!d.d && !e.ctrlKey && !e.metaKey) { e.preventDefault(); ver(d); }
    } }, cara, d.k === 'video' && el('span', { className: 'play' }, 'Vídeo'),
    el('span', { className: 'dato' }, el('b', { title: d.n }, d.n), el('small', {}, d.en && d.en !== aqui ? 'en ' + d.en.slice(aqui.length + 1) : (d.d ? '' : tam(d.t) + ' · ') + fecha(d.m)))));
  const caja = el('input', { type: 'checkbox', checked: elegidos.has(r), 'aria-label': 'Elegir ' + d.n, onchange() { this.checked ? elegidos.add(r) : elegidos.delete(r); li.classList.toggle('si', this.checked); barra(); } });
  li.append(el('label', { className: 'marcar' }, caja, el('span', {}, ico('si'))));
  return li;
}

// ---------------------------------------------------------------- elegidos
function barra() {
  const b = $('#barra'); b.hidden = !elegidos.size; if (!elegidos.size) return;
  const ds = vistos.filter(d => elegidos.has(rutaDe(d))), rutas = [...elegidos];
  const uno = ds.length === 1 && rutas.length === 1 ? ds[0] : null;
  // Si vienen de una búsqueda pueden estar en carpetas distintas: el ZIP lleva la ruta desde aquí
  const mismas = rutas.every(r => r.slice(0, r.lastIndexOf('/')) === aqui);
  b.replaceChildren(el('p', {}, `${cuantos(rutas.length, 'elegido', 'elegidos')} · ${tam(ds.reduce((s, d) => s + d.t, 0))}`),
    el('button', { className: 'boton luz', type: 'button', onclick() {
      if (uno && !uno.d) bajar('/f' + cod(rutas[0]) + '?bajar=1');
      else if (mismas) { const u = '/zip' + cod(aqui) + '?' + rutas.map(r => 'n=' + encodeURIComponent(r.slice(aqui.length + 1))).join('&'); u.length > 60000 ? aviso('Son demasiados: baja la carpeta entera') : bajar(u); }
      else aviso('Están en carpetas distintas: bájalos de uno en uno');
    } }, ico('bajar'), uno && !uno.d ? 'Bajar' : 'Bajar en ZIP'),
    nivel > 1 && uno && el('button', { className: 'boton', type: 'button', onclick: () => renombrar(uno, rutas[0]) }, ico('lapiz'), 'Renombrar'),
    nivel > 1 && el('button', { className: 'boton mal', type: 'button', onclick: () => borrar(rutas) }, ico('borrar'), 'Borrar'),
    el('button', { className: 'redondo', type: 'button', 'aria-label': 'No elegir nada', onclick() { elegidos.clear(); barra(); pinta(sala.querySelector('.busca input')?.value.trim()); } }, ico('cerrar')));
}
function bajar(u) { const a = el('a', { href: u, download: '' }); document.body.append(a); a.click(); a.remove(); aviso('Descarga en marcha'); }

function pregunta(titulo, texto, si, valor) {
  return new Promise(ok => {
    const campo = valor != null && el('input', { className: 'campo', value: valor, 'aria-label': titulo, required: true, autocomplete: 'off' });
    let r = null;
    cuadro.replaceChildren(el('form', { onsubmit(e) { e.preventDefault(); r = campo ? campo.value.trim() : true; cuadro.close(); } }, el('h2', {}, titulo), texto && el('p', {}, texto), campo,
      el('div', { className: 'acciones' }, el('button', { className: 'boton', type: 'button', onclick: () => cuadro.close() }, 'Cancelar'), el('button', { className: 'boton luz' }, si))));
    cuadro.onclose = () => ok(r); cuadro.showModal();
    if (campo) { campo.focus(); campo.setSelectionRange(0, valor.lastIndexOf('.') > 0 ? valor.lastIndexOf('.') : valor.length); }
  });
}
async function ordena(ruta, p) { try { await api(ruta + '?' + params(p), 'POST'); return true; } catch (e) { aviso(e.message); return false; } }
async function crear() { const n = await pregunta('Carpeta nueva', '', 'Crear', ''); if (n && await ordena('/api/carpeta', { ruta: aqui, nombre: n })) ir(); }
async function renombrar(d, r) { const n = await pregunta('Renombrar', '', 'Renombrar', d.n); if (n && n !== d.n && await ordena('/api/renombrar', { ruta: r, nombre: n })) ir(); }
async function borrar(rs) {
  if (!await pregunta(rs.length === 1 ? `¿Borrar «${rs[0].split('/').pop()}»?` : `¿Borrar ${rs.length} elementos?`, 'Se borran del teléfono para siempre. No hay papelera.', 'Borrar')) return;
  for (const r of rs) if (!await ordena('/api/borrar', { ruta: r })) break;
  ir();
}

// ---------------------------------------------------------------- subir
const cola = []; let subiendo = false;
function subir(fs) {
  if (!fs.length) return;
  const s = $('#subidas');
  if (s.hidden) s.replaceChildren(el('header', {}, 'Subidas', el('button', { className: 'redondo', type: 'button', 'aria-label': 'Cerrar', onclick() { subiendo ? aviso('Espera a que terminen') : s.hidden = true; } }, ico('cerrar'))));
  s.hidden = false;
  for (const f of fs) {
    const est = el('span', {}, 'En cola'), pr = el('progress', { max: 1, value: 0 }), fila = el('div', { className: 'sube' }, el('div', {}, el('span', {}, f.name), est), pr);
    s.append(fila); cola.push({ f, est, pr, fila, en: aqui });
  }
  if (!subiendo) sigue();
}
async function sigue() {
  subiendo = true; let x, bien = 0;
  while ((x = cola.shift())) {
    try { await manda(x); x.est.textContent = 'Listo'; x.pr.value = 1; bien++; } catch (e) { x.est.textContent = e.message; x.fila.classList.add('mal'); }
  }
  subiendo = false;
  if (bien) { aviso(cuantos(bien, 'archivo subido', 'archivos subidos')); if (!elegidos.size && !visor.open) ir(); }
}
const manda = ({ f, est, pr, en }) => new Promise((ok, mal) => {
  const x = new XMLHttpRequest();
  x.open('PUT', '/api/subir?' + params({ ruta: en, nombre: f.name })); x.setRequestHeader('X-Vitrina', '1');
  x.upload.onprogress = e => { pr.value = e.loaded / (e.total || 1); est.textContent = Math.floor(pr.value * 100) + ' %'; };
  x.onload = () => { if (x.status === 200) return ok(); if (x.status === 401) entrada(); let m = 'Falló'; try { m = JSON.parse(x.responseText).error; } catch { /* sin detalle */ } mal(new Error(m)); };
  x.onerror = () => mal(new Error('Se cortó')); x.send(f);
});
const trae = e => nivel > 0 && lista?.isConnected && [...(e.dataTransfer?.types || [])].includes('Files');
let dentro = 0;
addEventListener('dragenter', e => { if (trae(e)) { e.preventDefault(); dentro++; $('#soltar').hidden = false; } });
addEventListener('dragleave', e => { if (trae(e) && --dentro <= 0) { dentro = 0; $('#soltar').hidden = true; } });
addEventListener('dragover', e => e.preventDefault());
addEventListener('drop', e => {
  e.preventDefault(); dentro = 0; $('#soltar').hidden = true;
  if (!trae(e)) return;
  const its = [...e.dataTransfer.items].filter(i => i.kind === 'file'), carp = its.filter(i => i.webkitGetAsEntry?.()?.isDirectory).length;
  if (carp) aviso('Las carpetas no se pueden arrastrar enteras: entra en ellas y elige sus archivos');
  subir(its.filter(i => !i.webkitGetAsEntry?.()?.isDirectory).map(i => i.getAsFile()).filter(Boolean));
});

// ---------------------------------------------------------------- visor
const RAROS = ['HEIC', 'HEIF', 'DNG', 'TIF', 'TIFF'];
let mirando = null;
const visibles = () => vistos.filter(d => !d.d);
async function ver(d) {
  mirando = d;
  const r = rutaDe(d), u = '/f' + cod(r), v = visibles(), i = v.indexOf(d), lienzo = el('div', { className: 'lienzo' });
  const salta = n => el('button', { className: 'redondo paso ' + (n < 0 ? 'ant' : 'sig'), type: 'button', 'aria-label': n < 0 ? 'Anterior' : 'Siguiente', onclick: () => ver(v[i + n]) }, ico(n < 0 ? 'volver' : 'ir'));
  visor.replaceChildren(
    el('header', {}, el('p', {}, d.n, el('small', {}, tam(d.t) + (v.length > 1 ? ` · ${i + 1} de ${v.length}` : ''))),
      el('a', { className: 'boton', href: u + '?bajar=1', download: '' }, ico('bajar'), el('span', { className: 'esconde' }, 'Bajar')),
      el('button', { className: 'redondo', type: 'button', 'aria-label': 'Cerrar', onclick: () => visor.close() }, ico('cerrar'))), lienzo);
  if (i > 0) lienzo.append(salta(-1));
  if (i >= 0 && i < v.length - 1) lienzo.append(salta(1));
  const nada = () => el('div', { className: 'suena' }, dibujo(d.k, d.n), el('p', {}, 'El navegador no puede enseñar este archivo. Puedes bajarlo.'));
  const cambiaPor = function () { this.replaceWith(nada()); };
  if (d.k === 'imagen') lienzo.append(el('img', { src: RAROS.includes(extension(d.n)) ? mini(r, d.m, 1) : u, alt: d.n, onerror: cambiaPor }));
  else if (d.k === 'video') lienzo.append(el('video', { src: u, controls: true, autoplay: true, playsInline: true, onerror: cambiaPor }));
  else if (d.k === 'audio') lienzo.append(el('div', { className: 'suena' }, el('img', { src: mini(r, d.m), alt: '', onerror() { this.replaceWith(dibujo(d.k, d.n)); } }), el('audio', { src: u, controls: true, autoplay: true })));
  else if (d.k === 'pdf') lienzo.append(el('iframe', { src: u, title: d.n }));
  else if (d.k === 'texto') {
    const pre = el('pre', { tabIndex: 0 }, 'Abriendo…'); lienzo.append(pre);
    fetch(u, d.t > 400000 ? { headers: { Range: 'bytes=0-399999' } } : {}).then(x => { if (!x.ok) throw 0; return x.text(); })
      .then(t => { pre.textContent = t + (d.t > 400000 ? '\n\n… El archivo sigue: bájalo para verlo entero.' : ''); }).catch(() => pre.replaceWith(nada()));
  } else lienzo.append(nada());
  if (!visor.open) visor.showModal();
}
visor.addEventListener('close', () => { visor.replaceChildren(); mirando = null; });
visor.addEventListener('keydown', e => {
  if (/VIDEO|AUDIO/.test(e.target.tagName)) return;
  const v = visibles(), n = v[v.indexOf(mirando) + (e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : NaN)];
  if (n) { e.preventDefault(); ver(n); }
});
let x0 = null;
visor.addEventListener('touchstart', e => { x0 = e.touches.length === 1 && mirando?.k === 'imagen' ? e.touches[0].clientX : null; }, { passive: true });
visor.addEventListener('touchend', e => {
  if (x0 == null) return;
  const dx = e.changedTouches[0].clientX - x0, v = visibles(), n = v[v.indexOf(mirando) + (dx < 0 ? 1 : -1)]; x0 = null;
  if (Math.abs(dx) > 70 && (visualViewport?.scale || 1) < 1.05 && n) ver(n);
});

addEventListener('hashchange', () => { if (visor.open) visor.close(); ir(); });
(async () => {
  try { const e = await api('/api/estado'); equipo = e.equipo; if (!e.dentro) return entrada(); } catch (e) { aviso(e.message); }
  $('#alto').hidden = false; ir();
})();
