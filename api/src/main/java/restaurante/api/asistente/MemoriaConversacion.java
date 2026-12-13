package restaurante.api.asistente;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Los últimos intercambios de cada usuario, para entender "y también al pozole".
 * Se olvida tras 15 minutos sin hablar: una conversación vieja solo confunde.
 * El resumen de cada turno lo escribe el código, no el modelo.
 */
@Component
public class MemoriaConversacion {

    static final int TURNOS = 4;
    static final Duration OLVIDO = Duration.ofMinutes(15);

    private record Hilo(ArrayDeque<InterpreteIA.Turno> turnos, Instant ultimo) {}

    private final Map<Long, Hilo> hilos = new ConcurrentHashMap<>();
    Supplier<Instant> reloj = Instant::now;

    public List<InterpreteIA.Turno> turnos(Long idUsuario) {
        var hilo = hilos.get(idUsuario);
        if (hilo == null || hilo.ultimo().isBefore(reloj.get().minus(OLVIDO))) {
            hilos.remove(idUsuario);
            return List.of();
        }
        synchronized (hilo.turnos()) { return List.copyOf(hilo.turnos()); }
    }

    public void agregar(Long idUsuario, String usuario, String resultado) {
        var vigentes = new ArrayDeque<>(turnos(idUsuario));
        vigentes.addLast(new InterpreteIA.Turno(usuario, resultado));
        while (vigentes.size() > TURNOS) vigentes.removeFirst();
        hilos.put(idUsuario, new Hilo(vigentes, reloj.get()));
    }
}
