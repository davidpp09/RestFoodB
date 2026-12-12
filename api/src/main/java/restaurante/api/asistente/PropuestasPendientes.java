package restaurante.api.asistente;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Propuestas en memoria, con caducidad. No van a la base a propósito: duran
 * minutos, y si el backend se reinicia (un despliegue) lo correcto es que se
 * pierdan y se pidan de nuevo con los precios del momento.
 */
@Component
public class PropuestasPendientes {

    public static final Duration VIGENCIA = Duration.ofMinutes(10);

    private final Map<String, Propuesta> pendientes = new ConcurrentHashMap<>();
    Supplier<Instant> reloj = Instant::now;

    public String nuevoId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    /** Crea, guarda y devuelve una propuesta nueva para ese usuario. */
    public Propuesta crear(Long idUsuario, String titulo, Cambio cambio, java.util.List<String> avisos) {
        var propuesta = new Propuesta(nuevoId(), idUsuario, reloj.get(), titulo, cambio, avisos == null ? java.util.List.of() : avisos);
        guardar(propuesta);
        return propuesta;
    }

    public void guardar(Propuesta propuesta) {
        purgar();
        pendientes.put(propuesta.id(), propuesta);
    }

    /** La saca de la lista: una propuesta se confirma o se cancela una sola vez. */
    public Optional<Propuesta> tomar(String id, Long idUsuario) {
        purgar();
        var propuesta = pendientes.get(id);
        // De otro usuario es como si no existiera: no se revela que existe.
        if (propuesta == null || !propuesta.idUsuario().equals(idUsuario)) return Optional.empty();
        return Optional.ofNullable(pendientes.remove(id));
    }

    private void purgar() {
        var limite = reloj.get().minus(VIGENCIA);
        pendientes.values().removeIf(p -> p.creada().isBefore(limite));
    }
}
