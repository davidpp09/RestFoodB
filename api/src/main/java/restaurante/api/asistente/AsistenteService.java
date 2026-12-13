package restaurante.api.asistente;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import restaurante.api.asistente.PlanificadorPrecios.*;
import restaurante.api.categoria.CategoriaRepository;
import restaurante.api.infra.errores.ValidacionException;
import restaurante.api.precio.CampoPrecio;
import restaurante.api.precio.GrupoPrecioRepository;
import restaurante.api.precio.HistorialPrecioService;
import restaurante.api.producto.DatosActualizacionProducto;
import restaurante.api.producto.ProductoRepository;
import restaurante.api.usuario.Usuario;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static restaurante.api.asistente.Parametros.*;

/**
 * Orquesta el asistente: pide al modelo que interprete la frase, valida lo que
 * devolvió, y convierte cada acción en una tarjeta calculada por código.
 *
 * Nada se escribe desde {@link #mensaje}: se consultan reportes o se preparan
 * propuestas. Lo único que cambia algo (precios, carta, mesas) es
 * {@link #confirmar}, que no pasa por la IA.
 */
@Service
public class AsistenteService {

    private static final Logger log = LoggerFactory.getLogger(AsistenteService.class);
    static final int MAX_ACCIONES = 5;
    static final int MAX_OPCIONES = 6;
    static final int MAX_PLATILLOS_CONSULTA = 60;

    @Autowired private SaludSistema salud;
    @Autowired private InterpreteIA interprete;
    @Autowired private ProductoRepository productos;
    @Autowired private CategoriaRepository categorias;
    @Autowired private GrupoPrecioRepository grupos;
    @Autowired private HistorialPrecioService historial;
    @Autowired private BitacoraAsistenteRepository bitacora;
    @Autowired private PropuestasPendientes propuestas;
    @Autowired private MemoriaConversacion memoria;
    @Autowired private ObjectMapper json;
    @Autowired private SaldoAsistente saldo;
    @Autowired private ReportesAsistente reportes;
    @Autowired private CartaAsistente cartaAsistente;
    @Autowired private MesasAsistente mesas;

    @Value("${asistente.limite-diario:150}")
    private int limiteDiario;

    /** Foto de la carta del momento. Sin transacción abierta mientras se espera al modelo. */
    private record Carta(List<Platillo> platillos, List<Grupo> grupos, List<String> categorias) {}

    // ───────────────────────── mensaje ─────────────────────────

    public DatosRespuestaAsistente mensaje(String texto, Usuario usuario) {
        if (bitacora.countByTipoAndFechaAfter(BitacoraAsistente.Tipo.MENSAJE, LocalDateTime.now().minusHours(24)) >= limiteDiario) {
            throw new ValidacionException("Se alcanzó el tope de " + limiteDiario + " órdenes en 24 horas. Es un freno de gasto; se puede subir en asistente.limite-diario.");
        }
        var carta = leerCarta();
        Interpretacion interpretacion;
        try {
            interpretacion = interprete.interpretar(texto, memoria.turnos(usuario.getId_usuarios()), carta.categorias(), esDev(usuario));
        } catch (ValidacionException e) {
            return registrar(usuario, texto, null, List.of(Tarjeta.error(e.getMessage())));
        } catch (RuntimeException e) {
            log.warn("El asistente no respondió: {}", e.toString());
            return registrar(usuario, texto, null, List.of(Tarjeta.error("El asistente no respondió. Intenta otra vez en un momento.")));
        }

        var tarjetas = new ArrayList<Tarjeta>();
        var acciones = interpretacion.acciones();
        if (acciones.isEmpty()) {
            String respuesta = PlanificadorPrecios.blanco(interpretacion.texto())
                    ? "No entendí la orden. ¿Me la repites con otras palabras?" : interpretacion.texto();
            tarjetas.add(Tarjeta.texto(respuesta));
        }
        for (int i = 0; i < acciones.size(); i++) {
            if (i == MAX_ACCIONES) {
                tarjetas.add(Tarjeta.error("Solo hago " + MAX_ACCIONES + " cosas por orden; las demás no se hicieron. Pídemelas aparte."));
                break;
            }
            try {
                tarjetas.add(ejecutar(acciones.get(i), carta, usuario));
            } catch (ValidacionException e) {
                tarjetas.add(Tarjeta.error(e.getMessage()));
            }
        }
        return registrar(usuario, texto, interpretacion, tarjetas);
    }

    private Carta leerCarta() {
        var delDia = categorias.findCategoriaDelDia().map(c -> c.getId_categorias()).orElse(null);
        // Los platillos del día quedan fuera: tienen un solo precio que maneja el
        // repartidor desde su pantalla, y un ajuste por lote los desincronizaría.
        var platillos = productos.findAllWithCategoria().stream()
                .filter(p -> !Objects.equals(p.getCategoria().getId_categorias(), delDia))
                .map(p -> new Platillo(p.getId_productos(), p.getNombre(), p.getCategoria().getNombre(),
                        p.getPrecio_comida(), p.getPrecio_desayuno()))
                .sorted(Comparator.comparing(Platillo::id))
                .toList();
        var listaGrupos = grupos.listarConProductos().stream()
                .map(g -> new Grupo(g.getNombre(), g.getCampo(), g.getProductos().stream()
                        .filter(p -> !Boolean.TRUE.equals(p.getEliminado()))
                        .map(p -> p.getId_productos()).sorted().toList()))
                .toList();
        var nombresCategorias = platillos.stream().map(Platillo::categoria).distinct().sorted().toList();
        return new Carta(platillos, listaGrupos, nombresCategorias);
    }

    static boolean esDev(Usuario usuario) {
        return usuario.getRol() == restaurante.api.usuario.Roles.DEV;
    }

    private Tarjeta ejecutar(Accion accion, Carta carta, Usuario usuario) {
        var p = accion.parametros();
        // Segunda barrera: al ADMIN ni se le ofrecen, pero si el modelo la pidiera igual, aquí se corta.
        if (HerramientasAsistente.esSoloDev(accion.herramienta()) && !esDev(usuario)) {
            throw new ValidacionException("Esa consulta es solo para el desarrollador.");
        }
        return switch (accion.herramienta()) {
            case HerramientasAsistente.CONSULTAR -> consultar(p, carta);
            case HerramientasAsistente.PROPONER -> proponer(p, carta, usuario);
            case HerramientasAsistente.SALDO -> Tarjeta.saldo(saldo.saldo());
            case HerramientasAsistente.VENTAS -> reportes.ventas(p);
            case HerramientasAsistente.PLATILLOS_VENDIDOS -> reportes.platillos(p, carta.platillos(), carta.categorias());
            case HerramientasAsistente.VENTAS_PERSONA -> reportes.personas(p);
            case HerramientasAsistente.CANCELADOS -> reportes.cancelados(p);
            case HerramientasAsistente.ALTA -> cartaAsistente.alta(p, usuario);
            case HerramientasAsistente.ESTADO -> cartaAsistente.estado(p, usuario);
            case HerramientasAsistente.HISTORIAL -> cartaAsistente.historial(p, carta.platillos());
            case HerramientasAsistente.MESAS -> mesas.consultar(p);
            case HerramientasAsistente.ASIGNAR -> mesas.asignar(p, usuario);
            case HerramientasAsistente.CUBRIR -> mesas.cubrir(p, usuario);
            case HerramientasAsistente.COMO_VAMOS -> reportes.comoVamos();
            case HerramientasAsistente.HORAS_PICO -> reportes.horasPico(p);
            case HerramientasAsistente.OLVIDADAS -> mesas.olvidadas(p);
            case HerramientasAsistente.SALUD -> salud.tarjeta();
            default -> throw new ValidacionException("El asistente pidió una acción desconocida: " + accion.herramienta());
        };
    }

    private Tarjeta consultar(Map<String, Object> p, Carta carta) {
        String campoPedido = opcion(p, "campo", "COMIDA", "DESAYUNO", "AMBOS");
        CampoPrecio campo = "AMBOS".equals(campoPedido) ? null : CampoPrecio.valueOf(campoPedido);
        var filtro = new Filtro(texto(p, "nombre"), texto(p, "categoria"), numero(p, "precio"));
        var encontrados = PlanificadorPrecios.filtrar(carta.platillos(), filtro, campo);
        if (encontrados.isEmpty()) {
            return Tarjeta.consulta("Precios", "No encontré platillos " + describirFiltro(filtro, campo) + ".", List.of());
        }
        var lista = encontrados.stream().limit(MAX_PLATILLOS_CONSULTA)
                .map(x -> new Tarjeta.PlatilloPrecio(x.id(), x.nombre(), x.categoria(), x.comida(), x.desayuno()))
                .toList();
        int n = encontrados.size();
        String mensaje = n == 1 ? "Encontré 1 platillo." : "Encontré " + n + " platillos."
                + (n > MAX_PLATILLOS_CONSULTA ? " Muestro los primeros " + MAX_PLATILLOS_CONSULTA + "." : "");
        return Tarjeta.consulta("Precios", mensaje, lista);
    }

    private Tarjeta proponer(Map<String, Object> p, Carta carta, Usuario usuario) {
        var campo = CampoPrecio.valueOf(opcion(p, "campo", "COMIDA", "DESAYUNO"));
        var operacion = Operacion.valueOf(opcion(p, "operacion", "SUMAR", "RESTAR", "FIJAR"));
        var monto = numero(p, "monto");
        if (monto == null) throw new ValidacionException("Falta el monto del cambio.");
        var filtro = new Filtro(texto(p, "nombre"), texto(p, "categoria"), numero(p, "precio_actual"));
        if (filtro.vacio()) {
            throw new ValidacionException("¿A qué platillos? Dime un nombre, una categoría o el precio que tienen hoy.");
        }
        var seleccion = PlanificadorPrecios.filtrar(carta.platillos(), filtro, campo);
        if (seleccion.isEmpty()) {
            throw new ValidacionException("No encontré platillos " + describirFiltro(filtro, campo) + ".");
        }

        // Un nombre que coincide con varios platillos es ambiguo: se pregunta cuál.
        if (!PlanificadorPrecios.blanco(filtro.nombre()) && seleccion.size() > 1) {
            if (seleccion.size() > MAX_OPCIONES) {
                throw new ValidacionException("Hay " + seleccion.size() + " platillos que coinciden con \"" + filtro.nombre()
                        + "\" (" + seleccion.stream().limit(8).map(Platillo::nombre).collect(Collectors.joining(", "))
                        + "…). Dime el nombre más completo.");
            }
            var opciones = new ArrayList<Tarjeta.Opcion>();
            for (var candidato : seleccion) {
                var plan = PlanificadorPrecios.planear(carta.platillos(), carta.grupos(), List.of(candidato), campo, operacion, monto);
                if (!plan.lineas().isEmpty()) {
                    opciones.add(new Tarjeta.Opcion(candidato.nombre(), Tarjeta.propuesta(
                            guardar(usuario, titulo(operacion, monto, campo, candidato.nombre()), campo, plan))));
                }
            }
            var todos = PlanificadorPrecios.planear(carta.platillos(), carta.grupos(), seleccion, campo, operacion, monto);
            if (!todos.lineas().isEmpty()) {
                opciones.add(new Tarjeta.Opcion("Todos (" + seleccion.size() + ")", Tarjeta.propuesta(
                        guardar(usuario, titulo(operacion, monto, campo, "los que coinciden con \"" + filtro.nombre() + "\""), campo, todos))));
            }
            if (opciones.isEmpty()) return sinCambios(todos);
            return Tarjeta.elegir("¿Cuál " + filtro.nombre() + "?", opciones);
        }

        var plan = PlanificadorPrecios.planear(carta.platillos(), carta.grupos(), seleccion, campo, operacion, monto);
        if (plan.lineas().isEmpty()) return sinCambios(plan);
        String alcance = seleccion.size() == 1 ? seleccion.get(0).nombre() : "platillos " + describirFiltro(filtro, campo);
        return Tarjeta.propuesta(guardar(usuario, titulo(operacion, monto, campo, alcance), campo, plan));
    }

    private Tarjeta sinCambios(Plan plan) {
        return Tarjeta.texto("No hay nada que cambiar. " + String.join(". ", plan.avisos()));
    }

    private Propuesta guardar(Usuario usuario, String titulo, CampoPrecio campo, Plan plan) {
        return propuestas.crear(usuario.getId_usuarios(), titulo, new Cambio.Precios(campo, plan.lineas()), plan.avisos());
    }

    // ───────────────────────── confirmar / cancelar ─────────────────────────

    /**
     * Aplica una propuesta. No llama a la IA. Cada tipo de cambio revisa primero
     * que nada haya cambiado desde la vista previa; si algo cambió, lanza
     * ValidacionException y la transacción completa se revierte: no se aplica NADA.
     */
    @Transactional
    public Tarjeta confirmar(String id, Usuario usuario) {
        var propuesta = propuestas.tomar(id, usuario.getId_usuarios()).orElseThrow(() -> new ValidacionException(
                "Esa propuesta ya no existe: caducó (duran " + PropuestasPendientes.VIGENCIA.toMinutes()
                        + " minutos), ya se confirmó o se canceló. Pídela de nuevo."));
        var cambio = propuesta.cambio();
        String mensaje;
        if (cambio instanceof Cambio.Precios precios) mensaje = aplicarPrecios(propuesta, precios, usuario);
        else if (cambio instanceof Cambio.AltaPlatillo alta) mensaje = cartaAsistente.aplicar(alta, usuario);
        else if (cambio instanceof Cambio.EstadoPlatillo estado) mensaje = cartaAsistente.aplicar(estado);
        else if (cambio instanceof Cambio.AsignarMesas asignar) mensaje = mesas.aplicar(asignar);
        else if (cambio instanceof Cambio.CubrirTurno cubrir) mensaje = mesas.aplicar(cubrir);
        else throw new IllegalStateException("Cambio sin aplicar: " + cambio);
        bitacora.save(new BitacoraAsistente(usuario, BitacoraAsistente.Tipo.CONFIRMACION, propuesta.id(),
                aJson(cambio), mensaje, null, null));
        memoria.agregar(usuario.getId_usuarios(), "(confirmó la propuesta)", "[se aplicó: " + propuesta.titulo() + "]");
        return Tarjeta.hecho(mensaje);
    }

    /**
     * Bloquea los platillos en orden de id (igual que los grupos de precio, para
     * no trabarse entre sí) y compara cada precio con el de la vista previa.
     */
    private String aplicarPrecios(Propuesta propuesta, Cambio.Precios cambio, Usuario usuario) {
        var campo = cambio.campo();
        for (var linea : cambio.lineas()) {
            var producto = productos.buscarParaEditar(linea.idProducto())
                    .orElseThrow(() -> new ValidacionException(linea.nombre() + " ya no existe. No se aplicó nada."));
            if (Boolean.TRUE.equals(producto.getEliminado())) {
                throw new ValidacionException(linea.nombre() + " se eliminó de la carta. No se aplicó nada; pide la propuesta otra vez.");
            }
            var actual = campo.leer(producto);
            if (actual == null || actual.compareTo(linea.anterior()) != 0) {
                throw new ValidacionException(producto.getNombre() + " cambió de precio desde la vista previa"
                        + (actual == null ? "" : " (ahora $" + PlanificadorPrecios.plano(actual) + ")")
                        + ". No se aplicó nada; pide la propuesta otra vez.");
            }
            producto.actualizar(new DatosActualizacionProducto(null,
                    campo == CampoPrecio.COMIDA ? linea.nuevo() : null,
                    campo == CampoPrecio.DESAYUNO ? linea.nuevo() : null, null, null), null);
            historial.registrar(producto, campo, actual, usuario, "ASISTENTE");
        }
        int n = cambio.lineas().size();
        return (n == 1 ? "Se actualizó 1 precio" : "Se actualizaron " + n + " precios") + ": " + propuesta.titulo() + ".";
    }

    public void cancelar(String id, Usuario usuario) {
        propuestas.tomar(id, usuario.getId_usuarios()).ifPresent(p -> {
            bitacora.save(new BitacoraAsistente(usuario, BitacoraAsistente.Tipo.CANCELACION, p.id(), null, p.titulo(), null, null));
            memoria.agregar(usuario.getId_usuarios(), "(canceló la propuesta)", "[se canceló: " + p.titulo() + "]");
        });
    }

    // ───────────────────────── registro ─────────────────────────

    private DatosRespuestaAsistente registrar(Usuario usuario, String texto, Interpretacion interpretacion, List<Tarjeta> tarjetas) {
        var resumen = tarjetas.stream().map(AsistenteService::resumir).collect(Collectors.joining(" "));
        bitacora.save(new BitacoraAsistente(usuario, BitacoraAsistente.Tipo.MENSAJE, texto,
                interpretacion == null ? null : aJson(interpretacion.acciones()), resumen,
                interpretacion == null ? null : (int) interpretacion.tokensEntrada(),
                interpretacion == null ? null : (int) interpretacion.tokensSalida()));
        memoria.agregar(usuario.getId_usuarios(), texto, resumen);
        return new DatosRespuestaAsistente(tarjetas, saldo.saldo());
    }

    /** Resumen de lo que pasó, escrito por el código, para la memoria y la bitácora. */
    static String resumir(Tarjeta t) {
        return switch (t.tipo()) {
            case PROPUESTA -> "[el sistema preparó la propuesta \"" + t.titulo() + "\"" + (t.lineas() == null ? ""
                    : " (" + nombres(t.lineas().stream().map(PlanificadorPrecios.Linea::nombre).toList()) + ")")
                    + ", esperando confirmación]";
            case ELEGIR -> "[el sistema preguntó cuál: " + nombres(t.opciones().stream().map(Tarjeta.Opcion::etiqueta).toList()) + "]";
            case CONSULTA -> "[el sistema mostró " + t.platillos().size() + " platillos: "
                    + nombres(t.platillos().stream().map(Tarjeta.PlatilloPrecio::nombre).toList()) + "]";
            case REPORTE -> "[el sistema mostró el reporte \"" + t.titulo() + "\"]";
            case SALDO -> "[el sistema mostró el saldo del asistente]";
            case TEXTO -> "[respuesta: " + t.mensaje() + "]";
            case ERROR -> "[no se pudo: " + t.mensaje() + "]";
            case HECHO -> "[" + t.mensaje() + "]";
        };
    }

    private static String nombres(List<String> nombres) {
        return nombres.stream().limit(8).collect(Collectors.joining(", ")) + (nombres.size() > 8 ? ", …" : "");
    }

    private String aJson(Object valor) {
        try { return json.writeValueAsString(valor); } catch (JsonProcessingException e) { return String.valueOf(valor); }
    }

    // ───────────────────────── textos ─────────────────────────

    static String titulo(Operacion operacion, BigDecimal monto, CampoPrecio campo, String alcance) {
        String m = "$" + PlanificadorPrecios.plano(monto);
        String precio = campo == CampoPrecio.COMIDA ? "precio de comida" : "precio de desayuno";
        return switch (operacion) {
            case SUMAR -> "Subir " + m + " al " + precio;
            case RESTAR -> "Bajar " + m + " al " + precio;
            case FIJAR -> "Poner en " + m + " el " + precio;
        } + " — " + alcance;
    }

    private static String describirFiltro(Filtro filtro, CampoPrecio campo) {
        var partes = new ArrayList<String>();
        if (!PlanificadorPrecios.blanco(filtro.nombre())) partes.add("que coincidan con \"" + filtro.nombre() + "\"");
        if (!PlanificadorPrecios.blanco(filtro.categoria())) partes.add("de la categoría " + filtro.categoria());
        if (filtro.precio() != null) {
            String de = campo == CampoPrecio.COMIDA ? " en comida" : campo == CampoPrecio.DESAYUNO ? " en desayuno" : "";
            partes.add("que cuesten $" + PlanificadorPrecios.plano(filtro.precio()) + de);
        }
        return String.join(" ", partes);
    }
}
