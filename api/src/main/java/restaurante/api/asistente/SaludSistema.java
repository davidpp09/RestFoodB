package restaurante.api.asistente;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import restaurante.api.infra.salud.ContadorErrores;
import restaurante.api.infra.websocket.SesionesWebSocket;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * "¿Está todo bien?": un chequeo del servidor de solo lectura, para el DEV.
 *
 * Los únicos comandos que corre son fijos ({@code systemctl show} y
 * {@code lpstat}), sin nada que venga del usuario ni del modelo, con un
 * tiempo límite. Si un dato no se puede leer (en CI no hay CUPS ni los
 * servicios de systemd), esa revisión dice "no disponible" y las demás siguen.
 */
@Component
public class SaludSistema {

    private static final Logger log = LoggerFactory.getLogger(SaludSistema.class);

    public enum Estado { BIEN, REVISAR, FALLA, NO_DISPONIBLE }

    public record Revision(String nombre, Estado estado, String valor, String nota) {}

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ContadorErrores errores;
    @Autowired private SesionesWebSocket sesiones;

    @Value("${asistente.salud.backups:${user.home}/backups/restfood}") private String carpetaBackups;
    @Value("${asistente.salud.release:${user.home}/deploys/restfood-backend/current.jar}") private String release;
    @Value("${asistente.salud.servicio-backup:restfood-backup.service}") private String servicioBackup;
    @Value("${asistente.salud.servicio-chequeo:restfood-salud.service}") private String servicioChequeo;

    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("H:mm");
    private static final DateTimeFormatter DIA_HORA = DateTimeFormatter.ofPattern("d MMM H:mm", Periodo.ES);

    public List<Revision> revisar() {
        var lista = new ArrayList<Revision>();
        lista.add(seguro("Backend", this::backend));
        lista.add(seguro("Base de datos", this::baseDeDatos));
        lista.add(seguro("Último backup", this::backup));
        lista.add(seguro("Chequeo cada 5 min", this::chequeo));
        lista.add(seguro("Disco", this::disco));
        lista.add(seguro("Impresoras", this::impresoras));
        lista.add(seguro("Errores (24 h)", this::errores));
        lista.add(seguro("Pantallas conectadas", this::pantallas));
        return lista;
    }

    private Revision seguro(String nombre, java.util.function.Supplier<Revision> revision) {
        try {
            return revision.get();
        } catch (RuntimeException e) {
            log.warn("No se pudo revisar {}: {}", nombre, e.toString());
            return new Revision(nombre, Estado.NO_DISPONIBLE, "No disponible", null);
        }
    }

    /** La tarjeta del asistente: un resumen arriba y una cifra por revisión. */
    public Tarjeta tarjeta() {
        var revisiones = revisar();
        var pendientes = revisiones.stream()
                .filter(r -> r.estado() == Estado.REVISAR || r.estado() == Estado.FALLA)
                .map(r -> r.nombre().toLowerCase(Periodo.ES)).toList();
        String resumen = pendientes.isEmpty() ? "Todo bien." : "Hay que revisar: " + String.join(", ", pendientes) + ".";
        var cifras = revisiones.stream().map(r -> new Tarjeta.Cifra(r.nombre(), r.valor(), switch (r.estado()) {
            case FALLA -> "Falla · " + r.nota();
            case REVISAR -> "Revisar · " + r.nota();
            default -> r.nota();
        })).toList();
        return Tarjeta.reporte("Salud del sistema", resumen, resumen, cifras, null);
    }

    // ───────────────────────── revisiones ─────────────────────────

    private Revision backend() {
        var arriba = Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime());
        var rt = Runtime.getRuntime();
        long usada = (rt.totalMemory() - rt.freeMemory()) * 100 / rt.maxMemory();
        String version = version().orElse("versión desconocida");
        var estado = usada >= 90 ? Estado.REVISAR : Estado.BIEN;
        return new Revision("Backend", estado, "Encendido hace " + MesasAsistente.hace(LocalDateTime.now().minus(arriba), LocalDateTime.now()),
                version + " · memoria " + usada + "%");
    }

    /** "fceb67d del 14 nov 18:09", a partir del nombre de la release: 20261114-180945-fceb67d.jar. */
    Optional<String> version() {
        try {
            var real = Path.of(release).toRealPath().getFileName().toString();
            var m = Pattern.compile("(\\d{8})-(\\d{6})-([0-9a-f]+)\\.jar").matcher(real);
            if (!m.matches()) return Optional.of(real);
            var cuando = LocalDateTime.parse(m.group(1) + m.group(2), DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
            return Optional.of(m.group(3) + " del " + cuando.format(DIA_HORA));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private Revision baseDeDatos() {
        long inicio = System.nanoTime();
        jdbc.queryForObject("SELECT COUNT(*) FROM productos", Integer.class);
        long ms = (System.nanoTime() - inicio) / 1_000_000;
        Long bytes = jdbc.queryForObject("SELECT COALESCE(SUM(data_length + index_length), 0) FROM information_schema.tables "
                + "WHERE table_schema = DATABASE()", Long.class);
        String tam = bytes == null ? "" : " · " + (bytes / (1024 * 1024)) + " MB";
        return new Revision("Base de datos", ms > 1000 ? Estado.REVISAR : Estado.BIEN, "Responde en " + ms + " ms", "MySQL" + tam);
    }

    private Revision backup() {
        Optional<Path> ultimo;
        try (Stream<Path> archivos = Files.list(Path.of(carpetaBackups))) {
            ultimo = archivos.filter(p -> p.getFileName().toString().endsWith(".sql.gz"))
                    .max(Comparator.comparing(p -> p.toFile().lastModified()));
        } catch (IOException e) {
            return new Revision("Último backup", Estado.NO_DISPONIBLE, "No disponible", "No se pudo leer la carpeta de backups");
        }
        if (ultimo.isEmpty()) return new Revision("Último backup", Estado.FALLA, "Ninguno", "No hay archivos de backup");
        var cuando = LocalDateTime.ofInstant(Instant.ofEpochMilli(ultimo.get().toFile().lastModified()), ZoneId.systemDefault());
        long horas = Duration.between(cuando, LocalDateTime.now()).toHours();
        var resultado = systemctl(servicioBackup, "Result");
        // El script termina con error si falla cualquier paso (set -e), incluida la subida a Drive.
        boolean ok = resultado.map("success"::equals).orElse(true);
        Estado estado = !ok ? Estado.FALLA : horas >= 50 ? Estado.FALLA : horas >= 26 ? Estado.REVISAR : Estado.BIEN;
        String nota = !ok ? "La última corrida falló (" + resultado.get() + ")"
                : resultado.isPresent() ? "Cifrado y subido a Drive" : "Sin dato del servicio";
        return new Revision("Último backup", estado, cuandoFue(cuando), nota);
    }

    private Revision chequeo() {
        var resultado = systemctl(servicioChequeo, "Result");
        var salida = systemctl(servicioChequeo, "ExecMainExitTimestamp").flatMap(SaludSistema::fechaSystemd);
        if (resultado.isEmpty() || salida.isEmpty()) {
            return new Revision("Chequeo cada 5 min", Estado.NO_DISPONIBLE, "No disponible", null);
        }
        long min = Duration.between(salida.get(), LocalDateTime.now()).toMinutes();
        boolean ok = "success".equals(resultado.get());
        Estado estado = !ok ? Estado.FALLA : min > 15 ? Estado.REVISAR : Estado.BIEN;
        return new Revision("Chequeo cada 5 min", estado, ok ? "Pasó" : "Falló",
                "Última vez hace " + MesasAsistente.duracion((int) Math.max(0, min)));
    }

    private Revision disco() {
        try {
            // El disco donde viven la base, los backups y las releases.
            var almacen = Files.getFileStore(Path.of(System.getProperty("user.home")));
            long libre = almacen.getUsableSpace() * 100 / almacen.getTotalSpace();
            long gb = almacen.getUsableSpace() / (1024L * 1024 * 1024);
            Estado estado = libre < 5 ? Estado.FALLA : libre < 10 ? Estado.REVISAR : Estado.BIEN;
            return new Revision("Disco", estado, libre + "% libre", gb + " GB disponibles");
        } catch (IOException e) {
            return new Revision("Disco", Estado.NO_DISPONIBLE, "No disponible", null);
        }
    }

    private Revision impresoras() {
        var estados = comando("lpstat", "-p");
        if (estados.isEmpty()) return new Revision("Impresoras", Estado.NO_DISPONIBLE, "No disponible", null);
        var lineas = estados.get().lines().filter(l -> l.startsWith("printer ")).toList();
        if (lineas.isEmpty()) return new Revision("Impresoras", Estado.REVISAR, "Ninguna", "CUPS no reporta impresoras");
        var apagadas = new ArrayList<String>();
        for (var l : lineas) {
            var nombre = l.split("\\s+")[1];
            if (l.contains("disabled")) apagadas.add(nombre);
        }
        long enCola = comando("lpstat", "-o").map(s -> s.lines().filter(x -> !x.isBlank()).count()).orElse(0L);
        int listas = lineas.size() - apagadas.size();
        Estado estado = !apagadas.isEmpty() ? Estado.FALLA : enCola > 0 ? Estado.REVISAR : Estado.BIEN;
        String nota = !apagadas.isEmpty() ? "Detenidas: " + String.join(", ", apagadas)
                : enCola > 0 ? enCola + (enCola == 1 ? " trabajo esperando" : " trabajos esperando") + " en la cola" : "Sin trabajos atorados";
        return new Revision("Impresoras", estado, listas + " de " + lineas.size() + " listas", nota);
    }

    private Revision errores() {
        long n = errores.desde(Instant.now().minus(Duration.ofHours(24)));
        var ultimo = errores.ultimo();
        String nota = ultimo.map(e -> "Último " + cuandoFue(LocalDateTime.ofInstant(e.cuando(), ZoneId.systemDefault()))
                + ": " + e.origen() + " — " + e.mensaje()).orElse("Desde que encendió el backend");
        return new Revision("Errores (24 h)", n == 0 ? Estado.BIEN : Estado.REVISAR, String.valueOf(n), n == 0 ? "Ninguno" : nota);
    }

    private Revision pantallas() {
        int n = sesiones.conectadas();
        return new Revision("Pantallas conectadas", Estado.BIEN, String.valueOf(n), "Tablets, cocina y admin en tiempo real");
    }

    // ───────────────────────── apoyo ─────────────────────────

    static String cuandoFue(LocalDateTime t) {
        var hoy = LocalDate.now();
        if (t.toLocalDate().equals(hoy)) return "Hoy " + t.format(HORA);
        if (t.toLocalDate().equals(hoy.minusDays(1))) return "Ayer " + t.format(HORA);
        return t.format(DIA_HORA);
    }

    private Optional<String> systemctl(String unidad, String propiedad) {
        return comando("systemctl", "show", "-p", propiedad, "--value", unidad).map(String::trim).filter(s -> !s.isEmpty());
    }

    /** "Sat 2026-12-12 14:46:38 CST" → hora local. */
    static Optional<LocalDateTime> fechaSystemd(String texto) {
        var m = Pattern.compile("(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})").matcher(texto);
        if (!m.find()) return Optional.empty();
        return Optional.of(LocalDateTime.parse(m.group(1).replace(' ', 'T')));
    }

    /** Corre un comando FIJO con tiempo límite. Vacío si no existe, tarda o falla. */
    Optional<String> comando(String... argumentos) {
        try {
            var pb = new ProcessBuilder(argumentos).redirectErrorStream(true);
            pb.environment().put("LANG", "C");
            pb.environment().put("LC_ALL", "C");
            var proceso = pb.start();
            if (!proceso.waitFor(3, TimeUnit.SECONDS)) {
                proceso.destroyForcibly();
                return Optional.empty();
            }
            var salida = new String(proceso.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return proceso.exitValue() == 0 ? Optional.of(salida) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
