package restaurante.api.infra.websocket;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Cuántas pantallas (tablets, cocina, admin) están conectadas por WebSocket ahora mismo. */
@Component
public class SesionesWebSocket {

    private final Set<String> sesiones = ConcurrentHashMap.newKeySet();

    @EventListener
    public void conectada(SessionConnectedEvent evento) {
        var id = (String) evento.getMessage().getHeaders().get("simpSessionId");
        if (id != null) sesiones.add(id);
    }

    @EventListener
    public void desconectada(SessionDisconnectEvent evento) {
        sesiones.remove(evento.getSessionId());
    }

    public int conectadas() { return sesiones.size(); }
}
