/* ══════════════════════════════════════════════════════════
   Bot de Barrido de Preservación Digital — lógica SPA
   Consume la API REST del propio Bot (doc §10). Sin dependencias.
   ══════════════════════════════════════════════════════════ */

// ─── Estado de la SPA ────────────────────────────────────────
let rutaSeleccionada = "";
let rutasSeleccionadas = [];      // lista multi-ruta para el análisis
let idAnalisisActual = null;
let idBarridoActual = null;
let ultimoBarridoTerminado = null;
let sondeoAnalisis = null;
let sondeoBarrido = null;
let ultimoArchivoVisto = "";
let siguiendoBarridoActivamente = false; // true mientras se sondea un barrido EN_CURSO (manual o programado)

// Examinador propio de Programación (paso 1 de esa vista)
let progRutaSeleccionada = "";
let progRutasSeleccionadas = [];
let progIdAnalisisActual = null;
let progSondeoAnalisis = null;

const TITULOS = {
  panel:         ["Panel", "Estado general del Bot de Preservación Digital"],
  barrido:       ["Barrido", "Examinar, analizar y convertir documentos del repositorio"],
  programacion:  ["Programación", "Ejecuciones automáticas del ciclo de preservación"],
  historial:     ["Historial", "Ejecuciones programadas o manuales — auditoría de Mercurio"],
  configuracion: ["Configuración", "Conexiones Oracle, FTP y SFTP — credenciales cifradas"]
};

// ─── Utilidades ──────────────────────────────────────────────
const $ = (id) => document.getElementById(id);

async function api(metodo, url, cuerpo) {
  const opciones = { method: metodo, headers: { "Content-Type": "application/json" } };
  if (cuerpo !== undefined) opciones.body = JSON.stringify(cuerpo);
  const respuesta = await fetch(url, opciones);
  if (!respuesta.ok) {
    let detalle = respuesta.statusText;
    try { detalle = (await respuesta.json()).message || detalle; } catch (e) { /* sin json */ }
    throw new Error(detalle);
  }
  return respuesta.json();
}

function mensaje(idElemento, texto, esError) {
  const el = $(idElemento);
  el.textContent = texto;
  el.style.color = esError ? "#ef4444" : "#10b981";
  setTimeout(() => { el.textContent = ""; }, 7000);
}

function ponerChip(id, texto, clase) {
  const el = $(id);
  el.textContent = texto;
  el.className = "chip " + clase;
}

function svgIcono(ref, color, tam) {
  return `<svg width="${tam}" height="${tam}" viewBox="0 0 24 24" fill="none"
          stroke="${color}" stroke-width="1.8"><use href="#${ref}"/></svg>`;
}

// ─── Actividad reciente (feed de la sesión) ──────────────────
function registrarActividad(titulo, detalle, tipo) {
  const feed = $("feedActividad");
  const vacio = feed.querySelector(".lista-vacia");
  if (vacio) vacio.remove();

  const colores = { ok: ["ic-verde", "#10b981", "i-check"],
                    mal: ["ic-rojo", "#ef4444", "i-rayo"],
                    info: ["ic-azul", "#1e5eff", "i-doc"],
                    proceso: ["ic-morado", "#8b5cf6", "i-media"] };
  const [clase, color, icono] = colores[tipo] || colores.info;
  const ahora = new Date();
  const fecha = ahora.toLocaleDateString("es-CO", { day: "2-digit", month: "2-digit", year: "numeric" });
  const hora = ahora.toLocaleTimeString("es-CO", { hour: "2-digit", minute: "2-digit", second: "2-digit" });

  const div = document.createElement("div");
  div.className = "lista-item";
  div.innerHTML = `
    <div class="item-avatar ${clase}">${svgIcono(icono, color, 16)}</div>
    <div class="item-textos">
      <div class="item-titulo">${titulo}</div>
      <div class="item-sub">${detalle}</div>
    </div>
    <div class="item-fecha"><div>${fecha}</div><div>${hora}</div></div>`;
  feed.prepend(div);
  while (feed.children.length > 10) feed.removeChild(feed.lastChild);
}

// ─── Navegación entre vistas ─────────────────────────────────
function irA(vista) {
  document.querySelectorAll(".vista").forEach(v => v.classList.add("oculto"));
  $("vista-" + vista).classList.remove("oculto");
  document.querySelectorAll(".nav-item").forEach(b =>
      b.classList.toggle("activo", b.dataset.vista === vista));
  const [titulo, sub] = TITULOS[vista];
  $("tituloVista").textContent = titulo;
  $("subtituloVista").textContent = sub;
  if (vista === "panel") cargarEstado();
  if (vista === "programacion") cargarProgramacion();
  if (vista === "historial") cargarHistorial();
}
document.querySelectorAll(".nav-item").forEach(b =>
    b.addEventListener("click", () => irA(b.dataset.vista)));

// Búsqueda de la topbar: Enter → abrir esa ruta en el examinador
$("busquedaRuta").addEventListener("keydown", (ev) => {
  if (ev.key === "Enter" && ev.target.value.trim()) {
    irA("barrido");
    listarCarpetas(ev.target.value.trim());
    ev.target.value = "";
  }
});

// ─── PANEL: estado general ───────────────────────────────────
function iconoConversor(nombre) {
  const n = nombre.toLowerCase();
  if (n.includes("libreoffice")) return ["ic-azul", "#1e5eff", "i-doc"];
  if (n.includes("imageio") || n.includes("imagen")) return ["ic-verde", "#10b981", "i-imagen"];
  if (n.includes("ffmpeg") || n.includes("jpeg2000")) return ["ic-morado", "#8b5cf6", "i-media"];
  if (n.includes("correo") || n.includes("msg")) return ["ic-naranja", "#f97316", "i-correo"];
  if (n.includes("verapdf")) return ["ic-rojo", "#ef4444", "i-escudo"];
  return ["ic-azul", "#1e5eff", "i-engrane"];
}

async function cargarEstado() {
  try {
    const e = await api("GET", "/api/estado");

    // Chips del hero
    const nombreMotor = e.motorBd === "sqlserver" ? "SQL Server" : "Oracle";
    $("chipBd").textContent = e.bdConfigurada ? (e.bdDisponible ? "Conectada" : "Sin conexión") : "Sin configurar";
    $("chipBdExtra").textContent = e.bdDisponible
        ? `${nombreMotor} · Mercurio · en línea` : `${nombreMotor} · Mercurio`;
    $("chipModo").textContent = (e.modoAcceso || "local").toUpperCase();
    $("chipProg").textContent = e.programacionActiva ? "Activa" : "Inactiva";
    $("chipSo").textContent = (e.so || "—").replace("Windows ", "Win ");

    // Tarjeta de conversores + semáforo
    const entradas = Object.entries(e.conversores || {});
    const listos = entradas.filter(([, d]) => d).length;
    const pct = entradas.length ? Math.round(listos * 100 / entradas.length) : 0;
    $("mConversores").textContent = `${listos}/${entradas.length}`;
    $("tConversores").textContent = pct + "%";
    $("tConversores").className = "tendencia " + (pct === 100 ? "t-ok" : pct >= 60 ? "t-info" : "t-mal");
    $("pctConversores").textContent = pct + "%";
    $("barraConversores").style.width = pct + "%";

    const lista = $("listaConversores");
    lista.innerHTML = "";
    for (const [nombre, disponible] of entradas) {
      const [clase, color, icono] = iconoConversor(nombre);
      const div = document.createElement("div");
      div.className = "lista-item";
      div.innerHTML = `
        <div class="item-avatar ${clase}">${svgIcono(icono, color, 17)}</div>
        <div class="item-textos"><div class="item-titulo">${nombre}</div>
        <div class="item-sub">${disponible ? "binario verificado" : "no encontrado o pendiente"}</div></div>
        <span class="chip ${disponible ? "chip-ok" : "chip-mal"}">${disponible ? "LISTO" : "NO DISPONIBLE"}</span>`;
      lista.appendChild(div);
    }

    // Indicadores laterales + aviso del wizard (doc §4.1 paso 3)
    $("indicadorBdTxt").textContent = e.bdDisponible ? "BD conectada"
        : (e.bdConfigurada ? "BD sin conexión" : "BD sin configurar");
    $("alertaBd").style.display = e.bdDisponible ? "none" : "block";
    $("avisoBd").classList.toggle("oculto", e.bdConfigurada);
    ponerChip("chipBdConfig", e.bdDisponible ? "Conectada" : "Sin conexión",
        e.bdDisponible ? "chip-ok" : "chip-mal");

    if (!e.bdConfigurada && document.querySelector(".vista:not(.oculto)").id === "vista-panel") {
      irA("configuracion"); // primer uso: llevar directo al wizard
    }
  } catch (err) {
    $("indicadorBdTxt").textContent = "API sin respuesta";
  }
}

function descargarUltimoInforme() {
  if (ultimoBarridoTerminado) {
    window.location.href = `/api/barrido/${ultimoBarridoTerminado}/reporte`;
  } else {
    registrarActividad("Sin informes disponibles", "Aún no se ha completado ningún barrido en esta sesión", "mal");
  }
}

// ─── BARRIDO paso 1: examinador ──────────────────────────────
async function listarCarpetas(ruta) {
  try {
    const modo = $("modoAcceso").value;
    const datos = await api("GET",
        `/api/explorador?modo=${modo}&ruta=${encodeURIComponent(ruta || "")}`);
    rutaSeleccionada = ruta || "";
    $("rutaActual").textContent = rutaSeleccionada || "(raíces del sistema)";
    $("btnAgregarRuta").disabled = !rutaSeleccionada;
    actualizarBotonAnalizar();

    const lista = $("listaCarpetas");
    lista.innerHTML = "";
    if (!datos.carpetas.length) {
      lista.innerHTML = `<div class="lista-vacia" style="padding:14px">Sin subcarpetas. Puede agregar la ruta actual con el botón de arriba.</div>`;
      return;
    }
    for (const carpeta of datos.carpetas) {
      const nombre = carpeta.replace(/[\\/]+$/, "").split(/[\\/]/).pop() || carpeta;
      const div = document.createElement("div");
      div.className = "carpeta-item";

      const check = document.createElement("input");
      check.type = "checkbox";
      check.className = "carpeta-check";
      check.dataset.ruta = carpeta;
      check.title = "Seleccionar esta ruta para el análisis/barrido";
      check.checked = rutasSeleccionadas.includes(carpeta);
      check.addEventListener("click", (ev) => ev.stopPropagation()); // no navegar al marcar
      check.addEventListener("change", () => {
        check.checked ? agregarRuta(carpeta) : quitarRutaPorValor(carpeta);
      });

      const texto = document.createElement("span");
      texto.className = "carpeta-nombre";
      texto.innerHTML = `${svgIcono("i-carpeta", "#f97316", 16)} ${nombre}`;
      texto.title = "Entrar a " + carpeta;
      texto.addEventListener("click", () => listarCarpetas(carpeta));

      div.appendChild(check);
      div.appendChild(texto);
      lista.appendChild(div);
    }
  } catch (err) {
    $("listaCarpetas").innerHTML =
        `<div class="lista-vacia" style="padding:14px">Error: ${err.message}</div>`;
  }
}

function subirNivel() {
  if (!rutaSeleccionada) return;
  const limpia = rutaSeleccionada.replace(/[\\/]+$/, "");
  const corte = Math.max(limpia.lastIndexOf("/"), limpia.lastIndexOf("\\"));
  listarCarpetas(corte > 1 ? limpia.substring(0, corte) : "");
}

// ─── Lista multi-ruta (paso 1) ───────────────────────────────
// Se puede agregar una ruta de dos formas: marcando su checkbox en el listado
// (sin navegar a ella) o navegando y pulsando "Agregar a la lista".
function agregarRuta(ruta) {
  if (!ruta || rutasSeleccionadas.includes(ruta)) return;
  rutasSeleccionadas.push(ruta);
  renderRutas();
  registrarActividad("Ruta agregada a la lista", ruta, "info");
}

function quitarRutaPorValor(ruta) {
  const i = rutasSeleccionadas.indexOf(ruta);
  if (i >= 0) {
    rutasSeleccionadas.splice(i, 1);
    renderRutas();
  }
}

function agregarRutaActual() {
  agregarRuta(rutaSeleccionada);
}

function quitarRuta(indice) {
  rutasSeleccionadas.splice(indice, 1);
  renderRutas();
}

function renderRutas() {
  const contenedor = $("listaRutas");
  if (!rutasSeleccionadas.length) {
    contenedor.innerHTML = "";
    contenedor.classList.add("oculto");
  } else {
    contenedor.classList.remove("oculto");
    contenedor.innerHTML = rutasSeleccionadas.map((ruta, i) => `
      <span class="ruta-chip" title="${ruta}">
        <span class="rc-num">${i + 1}</span>
        <span class="rc-ruta">${ruta}</span>
        <button class="rc-quitar" onclick="quitarRuta(${i})" title="Quitar esta ruta">✕</button>
      </span>`).join("");
  }
  // Mantiene sincronizados los checkboxes del listado actualmente visible
  // (p. ej. si se quita una ruta desde el chip, su checkbox debe destildarse)
  document.querySelectorAll("#listaCarpetas .carpeta-check").forEach(chk => {
    chk.checked = rutasSeleccionadas.includes(chk.dataset.ruta);
  });
  actualizarBotonAnalizar();
}

function actualizarBotonAnalizar() {
  const n = rutasSeleccionadas.length;
  $("btnAnalizarTxt").textContent =
      n > 1 ? `Analizar ${n} rutas` : n === 1 ? "Analizar 1 ruta" : "Analizar esta ruta";
  $("btnAnalizar").disabled = n === 0 && !rutaSeleccionada;
}

/** Rutas efectivas del análisis: la lista si tiene elementos; si no, la ruta actual. */
function rutasParaAnalizar() {
  return rutasSeleccionadas.length ? [...rutasSeleccionadas] : [rutaSeleccionada];
}

// ─── BARRIDO paso 2: análisis (solo lectura) ─────────────────
async function iniciarAnalisis() {
  const rutas = rutasParaAnalizar().filter(Boolean);
  if (!rutas.length) return;
  try {
    $("btnAnalizar").disabled = true;
    $("panelAnalisis").classList.remove("oculto");
    $("panelProgreso").classList.add("oculto");
    $("analisisError").classList.add("oculto");
    ponerChip("analisisEstado", "ANALIZANDO…", "chip-info");
    registrarActividad("Análisis iniciado",
        rutas.length > 1 ? rutas.length + " rutas: " + rutas.join(" · ") : rutas[0], "info");

    const r = await api("POST", "/api/analisis",
        { rutas: rutas, modo: $("modoAcceso").value });
    idAnalisisActual = r.idAnalisis;

    clearInterval(sondeoAnalisis);
    sondeoAnalisis = setInterval(refrescarAnalisis, 2500);
    refrescarAnalisis();
  } catch (err) {
    ponerChip("analisisEstado", "ERROR", "chip-mal");
    mostrarErrorAnalisis(err.message);
    $("btnAnalizar").disabled = false;
  }
}

async function refrescarAnalisis() {
  try {
    const a = await api("GET", "/api/analisis/" + idAnalisisActual);
    $("mTotal").textContent = a.totalArchivos;
    $("mCon").textContent = a.conPreservacion;
    $("mSin").textContent = a.sinPreservacion;
    $("mFallidos").textContent = a.fallidosDefinitivos;
    $("mCola").textContent = a.enColaCronos;
    $("mNoVinc").textContent = a.noVinculables;

    if (a.estado === "FINALIZADO") {
      clearInterval(sondeoAnalisis);
      ponerChip("analisisEstado", "FINALIZADO", "chip-ok");
      $("btnAnalizar").disabled = false;
      $("btnBarrer").disabled = (a.sinPreservacion === 0 && a.fallidosDefinitivos === 0);
      // Tarjetas del panel (multi-ruta: ';' se muestra como separador legible)
      $("mSinPreservacion").textContent = a.sinPreservacion;
      $("mAnalisisRuta").textContent = a.rutaAnalizada.split(";").join("  ·  ");
      pintarDesglosePorRuta(a.porRuta);
      pintarNoVinculables(a.noVinculablesLista);
      registrarActividad("Análisis finalizado",
          `${a.sinPreservacion} sin preservación de ${a.totalArchivos} archivos`, "ok");
      verificarCheckpointPendiente(a.rutaAnalizada);
    } else if (a.estado === "ERROR") {
      clearInterval(sondeoAnalisis);
      ponerChip("analisisEstado", "ERROR", "chip-mal");
      mostrarErrorAnalisis(a.mensajeError);
      $("btnAnalizar").disabled = false;
      registrarActividad("Análisis con error", a.mensajeError || "", "mal");
    }
  } catch (err) {
    clearInterval(sondeoAnalisis);
    mostrarErrorAnalisis(err.message);
  }
}

/**
 * Progreso previo sin finalizar detectado en esta ruta exacta: se muestra SIEMPRE
 * al operador (nunca se reanuda en silencio — doc: incidente de reanudación
 * silenciosa, donde 34 de 47 documentos quedaron sin procesar porque el sistema
 * reutilizó automáticamente un checkpoint de una prueba anterior no relacionada).
 */
async function verificarCheckpointPendiente(rutaAnalizada) {
  const aviso = $("avisoCheckpointPrevio");
  $("chkReanudarCheckpoint").checked = false; // por defecto: iniciar desde cero (seguro)
  try {
    const r = await api("GET", "/api/barrido/checkpoint-pendiente?ruta=" + encodeURIComponent(rutaAnalizada));
    if (!r.hay) { aviso.classList.add("oculto"); return; }
    const fecha = new Date(r.info.guardadoEn);
    $("avisoCheckpointPrevioTxt").textContent =
        `Guardado el ${fecha.toLocaleDateString("es-CO")} a las ${fecha.toLocaleTimeString("es-CO")} · ` +
        `${r.info.procesados} procesados (${r.info.exitosos} exitosos, ${r.info.fallidos} fallidos, ${r.info.omitidos} no requerian conversión)`;
    aviso.classList.remove("oculto");
  } catch (e) { aviso.classList.add("oculto"); }
}

function mostrarErrorAnalisis(texto) {
  const el = $("analisisError");
  el.textContent = texto || "Error desconocido en el análisis";
  el.classList.remove("oculto");
}

/** Tabla "Documentos por ruta" del análisis multi-ruta (reutilizable desde Barrido y Programación). */
function pintarDesglosePorRuta(porRuta, idCaja, idCuerpo) {
  const caja = $(idCaja || "cajaPorRuta");
  const cuerpo = $(idCuerpo || "cuerpoPorRuta");
  if (!porRuta || !porRuta.length) {
    caja.classList.add("oculto");
    cuerpo.innerHTML = "";
    return;
  }
  cuerpo.innerHTML = porRuta.map(r => `
    <tr>
      <td title="${r.ruta}">${r.ruta}</td>
      <td>${r.totalArchivos}</td>
      <td class="celda-destacada">${r.sinPreservacion}</td>
      <td class="celda-ok">${r.conPreservacion}</td>
      <td>${r.enColaCronos}</td>
      <td class="${r.fallidosDefinitivos > 0 ? "celda-mal" : ""}">${r.fallidosDefinitivos}</td>
      <td>${r.noVinculables}</td>
    </tr>`).join("");
  caja.classList.remove("oculto");
}

/** Lista expandible de archivos "no vinculables" (sin registro en Mercurio), para diagnóstico. */
function pintarNoVinculables(lista) {
  const caja = $("cajaNoVinculables");
  const ul = $("listaNoVinculables");
  if (!lista || !lista.length) {
    caja.classList.add("oculto");
    ul.innerHTML = "";
    return;
  }
  ul.innerHTML = lista.map(ruta => `<li title="${ruta}">${ruta}</li>`).join("");
  caja.classList.remove("oculto");
}

// ─── BARRIDO paso 3: ejecución y progreso ────────────────────

/** Pinta el paso 3 en estado "iniciando" ANTES de llamar a la API. */
function prepararPanelProgreso() {
  $("panelProgreso").classList.remove("oculto");
  ["pProc", "pTotal", "pOk", "pFail", "pOmit"].forEach(id => $(id).textContent = "0");
  $("archivoActual").textContent = "Preparando el barrido…";
  $("pctProgreso").textContent = "";
  $("barraProgreso").classList.add("indeterminado");
  $("btnDetener").disabled = false;
  $("panelInforme").classList.add("oculto"); // el informe del barrido anterior se oculta
  ponerChip("barridoEstado", "INICIANDO…", "chip-info");
  $("panelProgreso").scrollIntoView({ behavior: "smooth", block: "start" });
}

function actualizarPillBarrido(estado, pct) {
  const pill = $("pillBarrido");
  pill.classList.remove("oculto", "pill-ok", "pill-mal", "pill-warn");
  if (estado === "EN_CURSO" || estado === "INICIANDO") {
    $("pillBarridoTxt").textContent = "Barrido en curso";
    $("pillBarridoPct").textContent = pct != null ? pct + "%" : "";
  } else {
    $("pillBarridoTxt").textContent = "Barrido " + estado.toLowerCase().replace("_", " ");
    $("pillBarridoPct").textContent = "";
    pill.classList.add(estado === "FINALIZADO" ? "pill-ok"
        : estado === "DETENIDO" ? "pill-warn" : "pill-mal");
  }
}

function irAlBarridoEnCurso() {
  irA("barrido");
  if (idBarridoActual) {
    $("panelProgreso").classList.remove("oculto");
    $("panelProgreso").scrollIntoView({ behavior: "smooth", block: "start" });
  }
}

async function iniciarBarrido() {
  // El paso 3 se muestra INMEDIATAMENTE, antes de la respuesta de la API
  prepararPanelProgreso();
  actualizarPillBarrido("INICIANDO", null);
  $("btnBarrer").disabled = true; // evita doble inicio (el backend tambien lo bloquea)
  try {
    const r = await api("POST", "/api/barrido", {
      idAnalisis: idAnalisisActual,
      incluirFallidosDefinitivos: $("chkReprocesar").checked,   // opt-in doc §5.2
      limiteArchivos: parseInt($("limiteArchivos").value || "0", 10),
      // Solo reanuda si el operador lo marcó explícitamente (ver verificarCheckpointPendiente)
      ignorarCheckpointPrevio: !$("chkReanudarCheckpoint").checked
    });
    idBarridoActual = r.idBarrido;
    siguiendoBarridoActivamente = true;
    ponerChip("barridoEstado", "EN CURSO", "chip-info");
    registrarActividad("Barrido iniciado", "Ejecución " + r.idBarrido.substring(0, 8), "proceso");

    clearInterval(sondeoBarrido);
    sondeoBarrido = setInterval(refrescarBarrido, 2000);
    refrescarBarrido();
  } catch (err) {
    $("barraProgreso").classList.remove("indeterminado");
    ponerChip("barridoEstado", "ERROR", "chip-mal");
    $("archivoActual").textContent = "No se pudo iniciar: " + err.message;
    $("pillBarrido").classList.add("oculto");
    $("btnBarrer").disabled = false;
    siguiendoBarridoActivamente = false;
    registrarActividad("No se pudo iniciar el barrido", err.message, "mal");
  }
}

async function refrescarBarrido() {
  try {
    const p = await api("GET", `/api/barrido/${idBarridoActual}/progreso`);
    $("pProc").textContent = p.procesados;
    $("pTotal").textContent = p.totales;
    $("pOk").textContent = p.exitosos;
    $("pFail").textContent = p.fallidos;
    $("pOmit").textContent = p.omitidos;
    $("archivoActual").textContent = p.archivoActual ? "→ " + p.archivoActual : "";
    const pct = p.totales > 0 ? Math.round(p.procesados * 100 / p.totales) : 0;
    if (p.totales > 0) {
      $("barraProgreso").classList.remove("indeterminado"); // ya hay datos reales
    }
    $("barraProgreso").style.width = Math.max(pct, 4) + "%";
    $("pctProgreso").textContent = pct + "%";
    if (p.estado === "EN_CURSO") {
      actualizarPillBarrido("EN_CURSO", pct);
    }

    if (p.archivoActual && p.archivoActual !== ultimoArchivoVisto) {
      ultimoArchivoVisto = p.archivoActual;
      const nombre = p.archivoActual.split(/[\\/]/).pop();
      registrarActividad("Procesando " + nombre, p.archivoActual, "proceso");
    }

    // Tarjetas del panel
    $("mConvertidos").textContent = p.exitosos;
    $("mFallidosPanel").textContent = p.fallidos;
    $("mBarridoDetalle").textContent = `${p.procesados} de ${p.totales} procesados`;

    if (p.estado !== "EN_CURSO") {
      clearInterval(sondeoBarrido);
      siguiendoBarridoActivamente = false; // libera el watcher global para la proxima ejecucion programada
      $("btnDetener").disabled = true;
      // El análisis usado queda DESACTUALIZADO: para otro barrido hay que re-analizar
      // (evita los "omitidos" masivos por reutilizar un análisis viejo)
      $("btnBarrer").disabled = true;
      ponerChip("analisisEstado", "DESACTUALIZADO — VUELVA A ANALIZAR", "chip-warn");
      $("archivoActual").textContent = "";
      $("barraProgreso").classList.remove("indeterminado");
      if (p.estado === "FINALIZADO") { $("barraProgreso").style.width = "100%"; $("pctProgreso").textContent = "100%"; }
      ponerChip("barridoEstado", p.estado.replace("_", " "),
          p.estado === "FINALIZADO" ? "chip-ok" : p.estado === "DETENIDO" ? "chip-warn" : "chip-mal");
      actualizarPillBarrido(p.estado, null);
      const avisoProg = document.getElementById("avisoEjecucionProg");
      if (avisoProg) avisoProg.classList.add("oculto");
      ultimoBarridoTerminado = idBarridoActual;
      registrarActividad("Barrido " + p.estado.toLowerCase().replace("_", " "),
          `${p.exitosos} exitosos · ${p.fallidos} fallidos · ${p.omitidos} no requerian conversión`,
          p.estado === "FINALIZADO" ? "ok" : "mal");
      // El reporte se muestra automáticamente en pantalla al terminar (doc §11.3)
      cargarInformeBarrido(idBarridoActual);
    }
  } catch (err) {
    clearInterval(sondeoBarrido);
    siguiendoBarridoActivamente = false;
  }
}

/** Carga y pinta el informe consolidado (paso 4) al finalizar el barrido. */
async function cargarInformeBarrido(idBarrido) {
  try {
    const inf = await api("GET", `/api/barrido/${idBarrido}/informe`);

    $("iTotal").textContent = inf.totales;
    $("iOk").textContent = inf.exitosos;
    $("iFail").textContent = inf.fallidos;
    $("iOmit").textContent = inf.omitidos;
    $("iEstado").textContent = inf.estado;

    if (inf.inicioUtc && inf.finUtc) {
      const ms = new Date(inf.finUtc) - new Date(inf.inicioUtc);
      $("iDuracion").textContent = formatearDuracion(ms);
      const opts = { day: "2-digit", month: "2-digit", year: "numeric",
                     hour: "2-digit", minute: "2-digit", second: "2-digit" };
      $("informeRango").textContent =
          `Del ${new Date(inf.inicioUtc).toLocaleString("es-CO", opts)} `
          + `al ${new Date(inf.finUtc).toLocaleString("es-CO", opts)} (hora local)`;
    } else {
      $("iDuracion").textContent = "—";
    }

    const cuerpo = $("cuerpoInforme");
    if (!inf.registros.length) {
      cuerpo.innerHTML = `<tr><td colspan="5" class="lista-vacia">Sin registros de detalle.</td></tr>`;
    } else {
      cuerpo.innerHTML = inf.registros.map(r => `
        <tr>
          <td class="celda-archivo" title="${r.rutaArchivo || ""}">${(r.rutaArchivo || "").split(/[\\/]/).pop()}</td>
          <td><span class="chip-accion ca-${r.accion}">${r.accion}</span></td>
          <td>${r.formatoDestino || "—"}</td>
          <td>${r.duracionMs != null ? r.duracionMs + " ms" : "—"}</td>
          <td class="celda-causa" title="${r.causa || ""}">${r.causa || "—"}</td>
        </tr>`).join("");
    }

    $("lnkXlsx").href = `/api/barrido/${idBarrido}/reporte`;
    $("panelInforme").classList.remove("oculto");
    $("panelInforme").scrollIntoView({ behavior: "smooth", block: "start" });
  } catch (err) {
    registrarActividad("No se pudo cargar el reporte", err.message, "mal");
  }
}

function formatearDuracion(ms) {
  const s = Math.round(ms / 1000);
  if (s < 60) return s + " s";
  const min = Math.floor(s / 60), seg = s % 60;
  if (min < 60) return `${min} min ${seg} s`;
  const h = Math.floor(min / 60), m = min % 60;
  return `${h} h ${m} min`;
}

async function detenerBarrido() {
  if (!idBarridoActual) return;
  try {
    await api("POST", `/api/barrido/${idBarridoActual}/detener`);
    ponerChip("barridoEstado", "DETENIENDO…", "chip-warn");
  } catch (err) {
    registrarActividad("No se pudo detener", err.message, "mal");
  }
}

// ─── PROGRAMACIÓN paso 1: examinador propio (mismo patrón de Barrido) ────
// Evita tener que ir a la pestaña Barrido solo para elegir/cambiar rutas.

async function progListarCarpetas(ruta) {
  try {
    const modo = $("progModoAcceso").value;
    const datos = await api("GET",
        `/api/explorador?modo=${modo}&ruta=${encodeURIComponent(ruta || "")}`);
    progRutaSeleccionada = ruta || "";
    $("progRutaActual").textContent = progRutaSeleccionada || "(raíces del sistema)";
    $("progBtnAgregarRuta").disabled = !progRutaSeleccionada;

    const lista = $("progListaCarpetas");
    lista.innerHTML = "";
    if (!datos.carpetas.length) {
      lista.innerHTML = `<div class="lista-vacia" style="padding:14px">Sin subcarpetas. Puede agregar la ruta actual con el botón de arriba.</div>`;
      return;
    }
    for (const carpeta of datos.carpetas) {
      const nombre = carpeta.replace(/[\\/]+$/, "").split(/[\\/]/).pop() || carpeta;
      const div = document.createElement("div");
      div.className = "carpeta-item";

      const check = document.createElement("input");
      check.type = "checkbox";
      check.className = "carpeta-check";
      check.dataset.ruta = carpeta;
      check.title = "Seleccionar esta ruta para la programación";
      check.checked = progRutasSeleccionadas.includes(carpeta);
      check.addEventListener("click", (ev) => ev.stopPropagation()); // no navegar al marcar
      check.addEventListener("change", () => {
        check.checked ? progAgregarRuta(carpeta) : progQuitarRutaPorValor(carpeta);
      });

      const texto = document.createElement("span");
      texto.className = "carpeta-nombre";
      texto.innerHTML = `${svgIcono("i-carpeta", "#f97316", 16)} ${nombre}`;
      texto.title = "Entrar a " + carpeta;
      texto.addEventListener("click", () => progListarCarpetas(carpeta));

      div.appendChild(check);
      div.appendChild(texto);
      lista.appendChild(div);
    }
  } catch (err) {
    $("progListaCarpetas").innerHTML = `<div class="lista-vacia" style="padding:14px">Error: ${err.message}</div>`;
  }
}

function progSubirNivel() {
  if (!progRutaSeleccionada) return;
  const limpia = progRutaSeleccionada.replace(/[\\/]+$/, "");
  const corte = Math.max(limpia.lastIndexOf("/"), limpia.lastIndexOf("\\"));
  progListarCarpetas(corte > 1 ? limpia.substring(0, corte) : "");
}

function progAgregarRuta(ruta) {
  if (!ruta || progRutasSeleccionadas.includes(ruta)) return;
  progRutasSeleccionadas.push(ruta);
  progRenderRutas();
  registrarActividad("Ruta agregada a la programación", ruta, "info");
}

function progQuitarRutaPorValor(ruta) {
  const i = progRutasSeleccionadas.indexOf(ruta);
  if (i >= 0) {
    progRutasSeleccionadas.splice(i, 1);
    progRenderRutas();
  }
}

function progAgregarRutaActual() {
  progAgregarRuta(progRutaSeleccionada);
}

function progQuitarRuta(indice) {
  progRutasSeleccionadas.splice(indice, 1);
  progRenderRutas();
}

function progRenderRutas() {
  const contenedor = $("progListaRutas");
  if (!progRutasSeleccionadas.length) {
    contenedor.innerHTML = "";
    contenedor.classList.add("oculto");
  } else {
    contenedor.classList.remove("oculto");
    contenedor.innerHTML = progRutasSeleccionadas.map((ruta, i) => `
      <span class="ruta-chip" title="${ruta}">
        <span class="rc-num">${i + 1}</span>
        <span class="rc-ruta">${ruta}</span>
        <button class="rc-quitar" onclick="progQuitarRuta(${i})" title="Quitar esta ruta">✕</button>
      </span>`).join("");
  }
  // Mantiene sincronizados los checkboxes del listado actualmente visible
  document.querySelectorAll("#progListaCarpetas .carpeta-check").forEach(chk => {
    chk.checked = progRutasSeleccionadas.includes(chk.dataset.ruta);
  });
  $("progBtnAnalizar").disabled = progRutasSeleccionadas.length === 0;
}

/** Rutas efectivas para programar/analizar: la lista si tiene elementos; si no, la ruta actual del examinador. */
function progRutasParaUsar() {
  if (progRutasSeleccionadas.length) return [...progRutasSeleccionadas];
  return progRutaSeleccionada ? [progRutaSeleccionada] : [];
}

// ─── PROGRAMACIÓN: análisis opcional de las rutas seleccionadas ─────
// Reutiliza los mismos endpoints /api/analisis que Barrido, para ver cuántos
// documentos hacen falta por preservar SIN salir de la pestaña Programación.

async function progIniciarAnalisis() {
  const rutas = progRutasParaUsar();
  if (!rutas.length) return;
  try {
    $("progBtnAnalizar").disabled = true;
    $("progPanelAnalisis").classList.remove("oculto");
    registrarActividad("Análisis (Programación) iniciado",
        rutas.length > 1 ? rutas.length + " rutas: " + rutas.join(" · ") : rutas[0], "info");

    const r = await api("POST", "/api/analisis", { rutas, modo: $("progModoAcceso").value });
    progIdAnalisisActual = r.idAnalisis;

    clearInterval(progSondeoAnalisis);
    progSondeoAnalisis = setInterval(progRefrescarAnalisis, 2500);
    progRefrescarAnalisis();
  } catch (err) {
    $("progBtnAnalizar").disabled = false;
    registrarActividad("No se pudo analizar (Programación)", err.message, "mal");
  }
}

async function progRefrescarAnalisis() {
  try {
    const a = await api("GET", "/api/analisis/" + progIdAnalisisActual);
    $("progMTotal").textContent = a.totalArchivos;
    $("progMCon").textContent = a.conPreservacion;
    $("progMSin").textContent = a.sinPreservacion;
    $("progMFallidos").textContent = a.fallidosDefinitivos;
    $("progMCola").textContent = a.enColaCronos;
    $("progMNoVinc").textContent = a.noVinculables;
    pintarDesglosePorRuta(a.porRuta, "progCajaPorRuta", "progCuerpoPorRuta");

    if (a.estado === "FINALIZADO") {
      clearInterval(progSondeoAnalisis);
      $("progBtnAnalizar").disabled = false;
      registrarActividad("Análisis (Programación) finalizado",
          `${a.sinPreservacion} sin preservación de ${a.totalArchivos} archivos`, "ok");
    } else if (a.estado === "ERROR") {
      clearInterval(progSondeoAnalisis);
      $("progBtnAnalizar").disabled = false;
      registrarActividad("Análisis (Programación) con error", a.mensajeError || "", "mal");
    }
  } catch (err) {
    clearInterval(progSondeoAnalisis);
  }
}

// ─── PROGRAMACIÓN (calendario y hora, sin cron) ──────────────
const NOMBRES_DIAS = { 1: "lunes", 2: "martes", 3: "miércoles", 4: "jueves",
                       5: "viernes", 6: "sábados", 7: "domingos" };

function ajustarTipoProgramacion() {
  const tipo = $("progTipo").value;
  $("cajaFecha").classList.toggle("oculto", tipo !== "una-vez");
  $("cajaDias").classList.toggle("oculto", tipo !== "semanal");
  actualizarResumenProg();
}

function alternarDia(boton) {
  boton.classList.toggle("activo");
  actualizarResumenProg();
}

function diasSeleccionados() {
  return [...document.querySelectorAll(".dia-chip.activo")]
      .map(b => b.dataset.dia).join(",");
}

function actualizarResumenProg() {
  const tipo = $("progTipo").value;
  const hora = $("progHora").value || "22:00";
  let texto;
  if (tipo === "una-vez") {
    const fecha = $("progFecha").value;
    if (!fecha) {
      texto = "Seleccione el día en el calendario y la hora de ejecución.";
    } else {
      const legible = new Date(fecha + "T00:00:00").toLocaleDateString("es-CO",
          { weekday: "long", year: "numeric", month: "long", day: "numeric" });
      texto = `Se ejecutará UNA SOLA VEZ el ${legible} a las ${hora}, y luego se desactivará automáticamente.`;
    }
  } else if (tipo === "semanal") {
    const dias = diasSeleccionados().split(",").filter(Boolean).map(d => NOMBRES_DIAS[d]);
    texto = dias.length
        ? `Se ejecutará los ${dias.join(", ")} a las ${hora}.`
        : "Seleccione al menos un día de la semana.";
  } else {
    texto = `Se ejecutará todos los días a las ${hora}.`;
  }
  if (!$("progActiva").checked) {
    texto += "  (Programación INACTIVA: active la casilla para que aplique.)";
  }
  $("resumenProg").textContent = texto;
}

async function cargarProgramacion() {
  try {
    const p = await api("GET", "/api/programacion");
    $("progActiva").checked = p.activa;
    $("progTipo").value = p.tipo || "diario";
    $("progFecha").value = p.fecha || "";
    $("progHora").value = p.hora || "22:00";
    const dias = (p.dias || "").split(",");
    document.querySelectorAll(".dia-chip").forEach(b =>
        b.classList.toggle("activo", dias.includes(b.dataset.dia)));
    // Las rutas guardadas se muestran como chips en el examinador propio de Programación
    progRutasSeleccionadas = (p.rutas || "").split(/[;,]\s*/).map(r => r.trim()).filter(Boolean);
    progRenderRutas();
    $("progLimite").value = p.limiteArchivos;
    $("progHilos").value = p.hilos;
    $("progDestinatarios").value = p.destinatarios;
    ponerChip("chipProgEstado", p.activa ? "Activa" : "Inactiva", p.activa ? "chip-ok" : "chip-info");
    ajustarTipoProgramacion();
  } catch (err) {
    mensaje("progMsg", "No se pudo cargar: " + err.message, true);
  }
}

async function guardarProgramacion() {
  const tipo = $("progTipo").value;
  if (tipo === "una-vez" && !$("progFecha").value) {
    mensaje("progMsg", "Seleccione el día en el calendario", true);
    return;
  }
  if (tipo === "semanal" && !diasSeleccionados()) {
    mensaje("progMsg", "Seleccione al menos un día de la semana", true);
    return;
  }
  if (!progRutasSeleccionadas.length) {
    mensaje("progMsg", "Agregue al menos una ruta con el examinador de arriba", true);
    return;
  }
  try {
    await api("POST", "/api/programacion", {
      activa: String($("progActiva").checked),
      tipo: tipo,
      fecha: $("progFecha").value,
      hora: $("progHora").value || "22:00",
      dias: diasSeleccionados(),
      rutas: progRutasSeleccionadas.join("; "),
      limiteArchivos: $("progLimite").value,
      hilos: $("progHilos").value,
      destinatarios: $("progDestinatarios").value.trim()
    });
    mensaje("progMsg", "✓ Programación guardada (aplica sin reiniciar)", false);
    ponerChip("chipProgEstado", $("progActiva").checked ? "Activa" : "Inactiva",
        $("progActiva").checked ? "chip-ok" : "chip-info");
    registrarActividad("Programación guardada", $("resumenProg").textContent, "info");
  } catch (err) {
    mensaje("progMsg", "Error: " + err.message, true);
  }
}

// ─── CONFIGURACIÓN: BD — Oracle o SQL Server ─────────────────
let motorBdActivo = "oracle";

function cambiarMotorBd(motor) {
  motorBdActivo = motor;
  const esOracle = motor === "oracle";
  $("formBdOracle").classList.toggle("oculto", !esOracle);
  $("formBdSqlServer").classList.toggle("oculto", esOracle);
  $("tabBdOracle").classList.toggle("activo", esOracle);
  $("tabBdSqlServer").classList.toggle("activo", !esOracle);
}

function urlOracle() {
  return `jdbc:oracle:thin:@//${$("bdHost").value.trim()}:${$("bdPuerto").value}/${$("bdServicio").value.trim()}`;
}

// trustServerCertificate=true: estas redes internas de entidades suelen usar
// certificados autofirmados (mismo criterio pragmático que ya usa el proyecto
// en SFTP con PromiscuousVerifier para el host key).
function urlSqlServer() {
  return `jdbc:sqlserver://${$("bdHostSql").value.trim()}:${$("bdPuertoSql").value};`
       + `databaseName=${$("bdBaseDatos").value.trim()};encrypt=true;trustServerCertificate=true;loginTimeout=15`;
}

function urlBdActiva() {
  return motorBdActivo === "sqlserver" ? urlSqlServer() : urlOracle();
}

function hostBdActivo() {
  return motorBdActivo === "sqlserver" ? $("bdHostSql").value.trim() : $("bdHost").value.trim();
}

async function probarBd() {
  try {
    const r = await api("POST", "/api/config/bd/probar",
        { url: urlBdActiva(), usuario: $("bdUsuario").value.trim(), clave: $("bdClave").value,
          motor: motorBdActivo });
    r.ok ? mensaje("bdMsg", "✓ Conexión exitosa", false)
         : mensaje("bdMsg", "Falló: " + r.error, true);
  } catch (err) { mensaje("bdMsg", "Error: " + err.message, true); }
}

async function guardarBd() {
  try {
    await api("POST", "/api/config/bd",
        { url: urlBdActiva(), usuario: $("bdUsuario").value.trim(), clave: $("bdClave").value,
          motor: motorBdActivo });
    mensaje("bdMsg", "✓ Guardada (clave cifrada)", false);
    registrarActividad("Conexión " + (motorBdActivo === "sqlserver" ? "SQL Server" : "Oracle") + " guardada",
        hostBdActivo(), "ok");
    cargarEstado();
  } catch (err) { mensaje("bdMsg", "Error: " + err.message, true); }
}

// ─── CONFIGURACIÓN: pestañas de protocolo (estilo WinSCP) ────
function cambiarProtocolo(protocolo) {
  const esFtp = protocolo === "ftp";
  $("formFtp").classList.toggle("oculto", !esFtp);
  $("formSftp").classList.toggle("oculto", esFtp);
  $("tabFtp").classList.toggle("activo", esFtp);
  $("tabSftp").classList.toggle("activo", !esFtp);
  $("chipProtocolo").textContent = esFtp ? "FTP" : "SFTP";
}

// Puerto por defecto según el cifrado FTP: 21 (sin cifrado / explícito), 990 (implícito)
function ajustarPuertoFtp() {
  const cifrado = $("ftpCifrado").value;
  const actual = $("ftpPuerto").value;
  if (actual === "21" || actual === "990" || actual === "") {
    $("ftpPuerto").value = cifrado === "implicito" ? "990" : "21";
  }
}

// ─── CONFIGURACIÓN: FTP ──────────────────────────────────────
function datosFtp() {
  return { host: $("ftpHost").value.trim(), puerto: $("ftpPuerto").value,
           usuario: $("ftpUsuario").value.trim(), clave: $("ftpClave").value,
           cifrado: $("ftpCifrado").value };
}
async function probarFtp() {
  try {
    const r = await api("POST", "/api/config/ftp/probar", datosFtp());
    r.ok ? mensaje("ftpMsg", "✓ Conexión FTP exitosa", false)
         : mensaje("ftpMsg", "Falló: " + r.error, true);
  } catch (err) { mensaje("ftpMsg", "Error: " + err.message, true); }
}
async function guardarFtp() {
  try {
    await api("POST", "/api/config/ftp", datosFtp());
    mensaje("ftpMsg", "✓ Guardado. Modo de acceso: FTP", false);
    cargarEstado();
  } catch (err) { mensaje("ftpMsg", "Error: " + err.message, true); }
}

// ─── CONFIGURACIÓN: SFTP ─────────────────────────────────────
function datosSftp() {
  return { host: $("sftpHost").value.trim(), puerto: $("sftpPuerto").value,
           usuario: $("sftpUsuario").value.trim(), clave: $("sftpClave").value };
}
async function probarSftp() {
  try {
    const r = await api("POST", "/api/config/sftp/probar", datosSftp());
    r.ok ? mensaje("sftpMsg", "✓ Conexión SFTP exitosa", false)
         : mensaje("sftpMsg", "Falló: " + r.error, true);
  } catch (err) { mensaje("sftpMsg", "Error: " + err.message, true); }
}
async function guardarSftp() {
  try {
    await api("POST", "/api/config/sftp", datosSftp());
    mensaje("sftpMsg", "✓ Guardado. Modo de acceso: SFTP", false);
    cargarEstado();
  } catch (err) { mensaje("sftpMsg", "Error: " + err.message, true); }
}

// ─── Arranque ────────────────────────────────────────────────
(function () {
  const hoy = new Date().toLocaleDateString("es-CO",
      { weekday: "long", year: "numeric", month: "long", day: "numeric" });
  $("fechaHoy").textContent = hoy.charAt(0).toUpperCase() + hoy.slice(1);
})();
// Navegación por hash: http://localhost:8025/#configuracion abre esa vista
const vistaInicial = location.hash.replace("#", "");
if (TITULOS[vistaInicial]) irA(vistaInicial);
cargarEstado();
listarCarpetas("");
progListarCarpetas("");

/**
 * Detecta un barrido EN CURSO — manual (recarga de página) o disparado por la
 * PROGRAMACIÓN — y retoma el seguimiento: reaparece la píldora global, el
 * panel de progreso y el aviso de "ejecución en proceso" en Programación.
 * Se llama una vez al cargar y luego en un intervalo (ver mas abajo), asi que
 * cuando llegue la hora programada, la interfaz lo muestra sin recargar.
 */
async function verificarBarridoActivo() {
  if (siguiendoBarridoActivamente) return; // ya se esta seguimiento uno; no duplicar
  try {
    const r = await api("GET", "/api/barrido/activo");
    if (!r.activo) return;
    idBarridoActual = r.progreso.idBarrido;
    siguiendoBarridoActivamente = true;
    $("panelProgreso").classList.remove("oculto");
    ponerChip("barridoEstado", "EN CURSO", "chip-info");
    const pct = r.progreso.totales > 0 ? Math.round(r.progreso.procesados * 100 / r.progreso.totales) : null;
    actualizarPillBarrido("EN_CURSO", pct);
    const avisoProg = document.getElementById("avisoEjecucionProg");
    if (avisoProg) avisoProg.classList.remove("oculto");
    clearInterval(sondeoBarrido);
    sondeoBarrido = setInterval(refrescarBarrido, 2000);
    refrescarBarrido();
    registrarActividad("Ejecución en curso detectada",
        "Se retomó el seguimiento del barrido " + idBarridoActual.substring(0, 8), "proceso");
  } catch (e) { /* API no disponible: se reintenta en el siguiente tick */ }
}

verificarBarridoActivo();               // revisión inmediata al cargar la página

// ─── HISTORIAL: ejecuciones programadas o manuales (auditoría MERT_AUDI) ──
const CHIP_ESTADO_HISTORIAL = {
  FINALIZADO:    "chip-ok",
  EN_CURSO:      "chip-info",
  ERROR:         "chip-mal",
  DETENIDO:      "chip-warn",
  INTERRUMPIDO:  "chip-warn",
  DESCARTADO:    "chip-warn",
  SIN_FINALIZAR: "chip-warn"
};

/** Fecha en dos lineas (fecha arriba, hora abajo) para que la columna no se vea apretada. */
function celdaFechaHistorial(iso) {
  if (!iso) return `<span class="fecha-vacia">—</span>`;
  const d = new Date(iso);
  if (isNaN(d)) return `<span class="fecha-vacia">—</span>`;
  const fecha = d.toLocaleDateString("es-CO", { day: "2-digit", month: "2-digit", year: "numeric" });
  const hora = d.toLocaleTimeString("es-CO", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
  return `<div class="fecha-linea">${fecha}</div><div class="hora-linea">${hora}</div>`;
}

function duracionHistorial(inicioIso, finIso) {
  if (!inicioIso || !finIso) return "—";
  const ms = new Date(finIso) - new Date(inicioIso);
  if (isNaN(ms) || ms < 0) return "—";
  const seg = Math.floor(ms / 1000);
  const h = Math.floor(seg / 3600), m = Math.floor((seg % 3600) / 60), s = seg % 60;
  if (h > 0) return `${h}h ${String(m).padStart(2, "0")}m`;
  if (m > 0) return `${m}m ${String(s).padStart(2, "0")}s`;
  return `${s}s`;
}

/** Click en una fila del historial: abre el informe de ESA ejecucion (doc: historial clicable). */
function verInformeHistorial(idEjecucion) {
  irA("barrido");
  cargarInformeBarrido(idEjecucion);
}

async function cargarHistorial() {
  const cuerpo = $("cuerpoHistorial");
  if (!cuerpo.dataset.wired) {
    // Delegacion de evento UNA sola vez: sobrevive a los innerHTML de abajo,
    // que reemplazan las filas en cada carga/refresco del historial.
    cuerpo.dataset.wired = "1";
    cuerpo.addEventListener("click", (ev) => {
      const fila = ev.target.closest("tr[data-id]");
      if (fila) verInformeHistorial(fila.dataset.id);
    });
  }
  cuerpo.innerHTML = `<tr><td colspan="11" style="text-align:center;color:#7c8aa5;padding:20px">Cargando…</td></tr>`;
  try {
    const lista = await api("GET", "/api/historial");
    if (!lista.length) {
      cuerpo.innerHTML = `<tr><td colspan="11" style="text-align:center;color:#7c8aa5;padding:20px">Aún no se ha registrado ninguna ejecución.</td></tr>`;
      return;
    }
    cuerpo.innerHTML = lista.map(h => `
      <tr class="fila-clic" data-id="${h.idEjecucion}" title="Ver el informe de esta ejecución">
        <td class="celda-fecha">${celdaFechaHistorial(h.inicio)}</td>
        <td class="celda-fecha">${celdaFechaHistorial(h.fin)}</td>
        <td>${duracionHistorial(h.inicio, h.fin)}</td>
        <td class="celda-archivo" title="${h.rutaAnalizada || ""}">${h.rutaAnalizada || "—"}</td>
        <td>${(h.modoAcceso || "—").toUpperCase()}</td>
        <td><span class="chip ${CHIP_ESTADO_HISTORIAL[h.estado] || "chip-info"}">${h.estado}</span></td>
        <td>${h.totalRecorridos == null ? "—" : h.totalRecorridos}</td>
        <td>${h.procesados}</td>
        <td class="celda-ok">${h.exitosos}</td>
        <td class="celda-mal">${h.fallidos}</td>
        <td>${h.omitidos}</td>
      </tr>`).join("");
  } catch (e) {
    cuerpo.innerHTML = `<tr><td colspan="11" style="text-align:center;color:#ef4444;padding:20px">No se pudo cargar el historial: ${e.message}</td></tr>`;
  }
}
setInterval(verificarBarridoActivo, 20000); // y cada 20 s, para detectar ejecuciones programadas
