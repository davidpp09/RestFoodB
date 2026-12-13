package restaurante.api.asistente;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import restaurante.api.asistente.Cambio.MesaAntes;
import restaurante.api.infra.errores.ValidacionException;
import restaurante.api.mesa.*;
import restaurante.api.asistente.ConsultasOperacion.CuentaAbierta;
import restaurante.api.usuario.Roles;
import restaurante.api.usuario.Usuario;
import restaurante.api.usuario.UsuarioRepository;

import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static restaurante.api.asistente.Parametros.*;

/**
 * Mesas y personal: ver qué mesas están abiertas y de quién son, asignar mesas
 * y cubrir un turno. Lo que cambia algo usa los mismos métodos que la pantalla
 * de Personal ({@link MesaService}), así que sus reglas aplican igual.
 */
@Component
public class MesasAsistente {

    static final int MAX_MESAS = 50;
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("H:mm");

    @Autowired private MesaRepository mesas;
    @Autowired private MesaService mesaService;
    @Autowired private ConsultasOperacion operacion;
    @Autowired private UsuarioRepository usuarios;
    @Autowired private PropuestasPendientes propuestas;

    // ───────────────────────── consultar ─────────────────────────

    @Transactional(readOnly = true)
    public Tarjeta consultar(Map<String, Object> p) {
        boolean soloAbiertas = "ABIERTAS".equals(opcion(p, "filtro", "ABIERTAS", "TODAS"));
        String meseraPedida = texto(p, "mesera");
        var activas = mesas.findTodasConAsignacion().stream().filter(m -> Boolean.TRUE.equals(m.getActiva()))
                .sorted(POR_NUMERO).toList();
        // PREPARANDO y SERVIDO: una cuenta servida pero sin cobrar sigue ocupando la mesa.
        Map<Long, CuentaAbierta> abiertas = operacion.cuentasAbiertas().stream().filter(c -> c.idMesa() != null)
                .collect(Collectors.toMap(CuentaAbierta::idMesa, Function.identity(), (a, b) -> a));
        var lista = activas;
        String de = "";
        if (meseraPedida != null) {
            var mesera = mesera(meseraPedida);
            lista = lista.stream().filter(m -> m.getUsuarioAsignado() != null
                    && m.getUsuarioAsignado().getId_usuarios().equals(mesera.getId_usuarios())).toList();
            de = " de " + mesera.getNombre();
        }
        if (soloAbiertas) lista = lista.stream().filter(m -> abiertas.containsKey(m.getId_mesas())).toList();
        long nAbiertas = activas.stream().filter(m -> abiertas.containsKey(m.getId_mesas())).count();
        String titulo = (soloAbiertas ? "Mesas abiertas" : "Mesas") + de;
        var cifras = List.of(new Tarjeta.Cifra("Abiertas ahora", nAbiertas + " de " + activas.size(), null));
        if (lista.isEmpty()) {
            String m = soloAbiertas ? "No hay mesas abiertas" + de + " ahora." : "No hay mesas" + de + ".";
            return Tarjeta.reporte(titulo, m, m, cifras, null);
        }
        var filas = lista.stream().map(m -> {
            var orden = abiertas.get(m.getId_mesas());
            String estado = orden == null ? "libre"
                    : "abierta " + orden.abierta().format(HORA) + " · " + orden.atiende();
            return List.of(m.getNumero(), Detalles.nombre(m.getUsuarioAsignado() == null ? null : m.getUsuarioAsignado().getNombre()), estado);
        }).toList();
        String voz = soloAbiertas ? "Hay " + lista.size() + (lista.size() == 1 ? " mesa abierta" : " mesas abiertas") + de + "."
                : titulo + ": " + lista.size() + ", " + nAbiertas + " abiertas.";
        return Tarjeta.reporte(titulo, null, voz, cifras, new Tarjeta.Tabla(List.of("Mesa", "Asignada a", "Ahora"), filas));
    }

    // ───────────────────────── olvidadas ─────────────────────────

    static final int MINUTOS_POR_DEFECTO = 120;

    /**
     * Cuentas abiertas hace más de N minutos (por defecto 2 horas), incluidas
     * las de días anteriores. Muestra también cuánto lleva sin pedir nada: una
     * mesa larga que sigue pidiendo no está olvidada; una quieta, quizá sí.
     */
    public Tarjeta olvidadas(Map<String, Object> p) {
        Integer pedidos = entero(p, "minutos");
        int minutos = pedidos == null ? MINUTOS_POR_DEFECTO : Math.max(15, Math.min(pedidos, 24 * 60));
        var ahora = java.time.LocalDateTime.now();
        var limite = ahora.minusMinutes(minutos);
        var viejas = operacion.cuentasAbiertas().stream().filter(c -> c.abierta().isBefore(limite)).toList();
        String titulo = "Cuentas abiertas hace más de " + duracion(minutos);
        if (viejas.isEmpty()) {
            String m = "No hay cuentas abiertas hace más de " + duracion(minutos) + ".";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        long deOtroDia = viejas.stream().filter(c -> c.abierta().toLocalDate().isBefore(ahora.toLocalDate())).count();
        var total = viejas.stream().map(CuentaAbierta::total).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        var filas = viejas.stream().map(c -> List.of(c.nombre() + " · " + c.atiende(),
                hace(c.abierta(), ahora), hace(c.ultimoMovimiento(), ahora))).toList();
        var cifras = new ArrayList<Tarjeta.Cifra>();
        cifras.add(new Tarjeta.Cifra("Cuentas", String.valueOf(viejas.size()), ReportesAsistente.dinero(total) + " sin cobrar"));
        if (deOtroDia > 0) cifras.add(new Tarjeta.Cifra("De días anteriores", String.valueOf(deOtroDia), "Se quedaron abiertas"));
        String voz = viejas.size() == 1 ? "Hay una cuenta abierta hace más de " + duracion(minutos) + ": " + viejas.get(0).nombre() + "."
                : "Hay " + viejas.size() + " cuentas abiertas hace más de " + duracion(minutos) + ".";
        return Tarjeta.reporte(titulo, null, voz, cifras, new Tarjeta.Tabla(List.of("Cuenta", "Abierta hace", "Sin pedir hace"), filas));
    }

    /** "2 h 15 min", "40 min", "3 días". */
    static String hace(java.time.LocalDateTime desde, java.time.LocalDateTime ahora) {
        long min = Math.max(0, java.time.Duration.between(desde, ahora).toMinutes());
        if (min >= 48 * 60) return (min / (24 * 60)) + " días";
        return duracion((int) min);
    }

    static String duracion(int minutos) {
        if (minutos < 60) return minutos + " min";
        int h = minutos / 60, m = minutos % 60;
        return h + " h" + (m == 0 ? "" : " " + m + " min");
    }

    // ───────────────────────── asignar ─────────────────────────

    @Transactional(readOnly = true)
    public Tarjeta asignar(Map<String, Object> p, Usuario usuario) {
        boolean sinAsignar = Boolean.TRUE.equals(p.get("dejar_sin_asignar"));
        String meseraPedida = texto(p, "mesera");
        Usuario mesera = null;
        if (!sinAsignar) {
            if (meseraPedida == null) throw new ValidacionException("¿A quién le asigno esas mesas?");
            mesera = mesera(meseraPedida);
        }
        var elegidas = resolverMesas(textos(p, "mesas"), entero(p, "desde"), entero(p, "hasta"));
        final Long idNueva = mesera == null ? null : mesera.getId_usuarios();
        var porCambiar = elegidas.stream()
                .filter(m -> !Objects.equals(idNueva, m.getUsuarioAsignado() == null ? null : m.getUsuarioAsignado().getId_usuarios()))
                .map(MesasAsistente::antes).toList();
        String quien = mesera == null ? "sin asignar" : mesera.getNombre();
        if (porCambiar.isEmpty()) {
            return Tarjeta.texto(elegidas.size() == 1 ? "La mesa " + elegidas.get(0).getNumero() + " ya está " + (mesera == null ? "sin asignar." : "con " + quien + ".")
                    : "Esas mesas ya están " + (mesera == null ? "sin asignar." : "con " + quien + "."));
        }
        String n = porCambiar.size() == 1 ? "la mesa " + porCambiar.get(0).numero() : porCambiar.size() + " mesas";
        String titulo = mesera == null ? "Dejar sin asignar " + n : "Asignar " + n + " a " + quien;
        var avisos = new ArrayList<String>();
        if (porCambiar.size() < elegidas.size()) avisos.add((elegidas.size() - porCambiar.size()) + " ya estaban con " + quien + ".");
        return Tarjeta.propuesta(propuestas.crear(usuario.getId_usuarios(), titulo,
                new Cambio.AsignarMesas(porCambiar, idNueva, mesera == null ? null : quien), avisos));
    }

    String aplicar(Cambio.AsignarMesas a) {
        verificarSinCambios(a.mesas());
        mesaService.asignar(new DatosAsignacionMesas(a.idUsuario(), a.mesas().stream().map(MesaAntes::idMesa).toList()));
        int n = a.mesas().size();
        return (n == 1 ? "La mesa " + a.mesas().get(0).numero() + " quedó " : n + " mesas quedaron ")
                + (a.nombre() == null ? "sin asignar." : "con " + a.nombre() + ".");
    }

    // ───────────────────────── cubrir turno ─────────────────────────

    @Transactional(readOnly = true)
    public Tarjeta cubrir(Map<String, Object> p, Usuario usuario) {
        String dePedida = texto(p, "de"), aPedida = texto(p, "a");
        if (dePedida == null || aPedida == null) throw new ValidacionException("Dime quién falta y quién la cubre.");
        var de = mesera(dePedida);
        var a = mesera(aPedida);
        if (de.getId_usuarios().equals(a.getId_usuarios())) throw new ValidacionException("Es la misma persona; dime a otra para cubrir.");
        var suyas = mesas.findAsignadasA(de.getId_usuarios()).stream().sorted(POR_NUMERO).map(MesasAsistente::antes).toList();
        if (suyas.isEmpty()) return Tarjeta.texto(de.getNombre() + " no tiene mesas asignadas.");
        String titulo = a.getNombre() + " cubre a " + de.getNombre() + ": " + suyas.size() + (suyas.size() == 1 ? " mesa" : " mesas");
        return Tarjeta.propuesta(propuestas.crear(usuario.getId_usuarios(), titulo,
                new Cambio.CubrirTurno(de.getId_usuarios(), de.getNombre(), a.getId_usuarios(), a.getNombre(), suyas), List.of()));
    }

    String aplicar(Cambio.CubrirTurno t) {
        var ahora = mesas.findAsignadasA(t.de()).stream().map(Mesa::getId_mesas).collect(Collectors.toSet());
        var antes = t.mesas().stream().map(MesaAntes::idMesa).collect(Collectors.toSet());
        if (!ahora.equals(antes)) {
            throw new ValidacionException("Las mesas de " + t.deNombre() + " cambiaron desde la vista previa. No se aplicó nada; pídelo otra vez.");
        }
        int n = mesaService.cubrirTurno(new DatosCubrirTurno(t.de(), t.a()));
        return (n == 1 ? "1 mesa de " : n + " mesas de ") + t.deNombre() + (n == 1 ? " pasó a " : " pasaron a ") + t.aNombre() + ".";
    }

    // ───────────────────────── apoyo ─────────────────────────

    private void verificarSinCambios(List<MesaAntes> previas) {
        for (var previa : previas) {
            var m = mesas.findByIdConAsignacion(previa.idMesa())
                    .orElseThrow(() -> new ValidacionException("La mesa " + previa.numero() + " ya no existe. No se aplicó nada."));
            Long ahora = m.getUsuarioAsignado() == null ? null : m.getUsuarioAsignado().getId_usuarios();
            if (!Boolean.TRUE.equals(m.getActiva()) || !Objects.equals(ahora, previa.idAntes())) {
                throw new ValidacionException("La mesa " + previa.numero() + " cambió desde la vista previa. No se aplicó nada; pídelo otra vez.");
            }
        }
    }

    private static MesaAntes antes(Mesa m) {
        var u = m.getUsuarioAsignado();
        return new MesaAntes(m.getId_mesas(), m.getNumero(), u == null ? null : u.getId_usuarios(), u == null ? null : u.getNombre());
    }

    /** Solo meseras activas: es a quien la pantalla de Personal deja asignar mesas. */
    private Usuario mesera(String pedida) {
        var meseras = usuarios.findAll().stream()
                .filter(u -> u.getRol() == Roles.MESERO && Boolean.TRUE.equals(u.getEstatus()))
                .sorted(Comparator.comparing(Usuario::getNombre)).toList();
        var encontradas = PlanificadorPrecios.buscarPorNombre(meseras, Usuario::getNombre, pedida);
        if (encontradas.isEmpty()) {
            throw new ValidacionException("No encontré a una mesera \"" + pedida + "\". Están: "
                    + meseras.stream().map(Usuario::getNombre).collect(Collectors.joining(", ")) + ".");
        }
        if (encontradas.size() > 1) {
            throw new ValidacionException("¿Cuál? " + encontradas.stream().map(Usuario::getNombre).collect(Collectors.joining(", ")) + ".");
        }
        return encontradas.get(0);
    }

    private List<Mesa> resolverMesas(List<String> pedidas, Integer desde, Integer hasta) {
        var activas = mesas.findTodasConAsignacion().stream().filter(m -> Boolean.TRUE.equals(m.getActiva())).sorted(POR_NUMERO).toList();
        var elegidas = new LinkedHashMap<Long, Mesa>();
        var faltan = new ArrayList<String>();
        for (var pedida : pedidas) {
            String q = limpiar(pedida);
            var m = activas.stream().filter(x -> mismaMesa(limpiar(x.getNumero()), q)).findFirst();
            if (m.isPresent()) elegidas.put(m.get().getId_mesas(), m.get()); else faltan.add(pedida);
        }
        if (desde != null || hasta != null) {
            if (desde == null || hasta == null || hasta < desde) throw new ValidacionException("Dime el rango completo: de qué mesa a qué mesa.");
            activas.stream().filter(x -> {
                var n = numero(x.getNumero());
                return n != null && n >= desde && n <= hasta;
            }).forEach(x -> elegidas.put(x.getId_mesas(), x));
        }
        if (!faltan.isEmpty()) throw new ValidacionException("No encontré " + (faltan.size() == 1 ? "la mesa " : "las mesas ") + String.join(", ", faltan) + ".");
        if (elegidas.isEmpty()) throw new ValidacionException("¿Qué mesas? Dime los números.");
        if (elegidas.size() > MAX_MESAS) throw new ValidacionException("Son demasiadas mesas de un jalón (máximo " + MAX_MESAS + ").");
        return List.copyOf(elegidas.values());
    }

    /** "Mesa 05" → "05"; "M5" se queda igual. */
    static String limpiar(String s) {
        return PlanificadorPrecios.normalizar(s).replaceFirst("^mesa ", "").replace(" ", "");
    }

    static boolean mismaMesa(String a, String b) {
        if (a.equals(b)) return true;
        Integer x = numero(a), y = numero(b);
        return x != null && x.equals(y);
    }

    static Integer numero(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    private static final Comparator<Mesa> POR_NUMERO = Comparator
            .comparing((Mesa m) -> numero(m.getNumero()) == null ? Integer.MAX_VALUE : numero(m.getNumero()))
            .thenComparing(Mesa::getNumero);
}
