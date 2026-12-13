package restaurante.api.infra.salud;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * Cuenta los ERROR que escribe el backend, en memoria, para que el asistente
 * pueda decir "hubo 3 errores en las últimas 24 horas" sin leer el journal.
 * Se reinicia con el backend: es una señal rápida, no un archivo de logs.
 */
@Component
public class ContadorErrores {

    static final int MAXIMO = 500;

    public record Error(Instant cuando, String origen, String mensaje) {}

    private final Deque<Error> errores = new ArrayDeque<>();
    private final AppenderBase<ILoggingEvent> appender = new AppenderBase<>() {
        @Override
        protected void append(ILoggingEvent evento) {
            if (!evento.getLevel().isGreaterOrEqual(Level.ERROR)) return;
            String origen = evento.getLoggerName().substring(evento.getLoggerName().lastIndexOf('.') + 1);
            String mensaje = evento.getFormattedMessage() == null ? "" : evento.getFormattedMessage();
            if (mensaje.length() > 160) mensaje = mensaje.substring(0, 160) + "…";
            registrar(new Error(Instant.ofEpochMilli(evento.getTimeStamp()), origen, mensaje));
        }
    };

    @PostConstruct
    void conectar() {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext contexto)) return;
        appender.setContext(contexto);
        appender.setName("contador-errores");
        appender.start();
        contexto.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(appender);
    }

    @PreDestroy
    void desconectar() {
        appender.stop();
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext contexto) {
            contexto.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(appender);
        }
    }

    synchronized void registrar(Error error) {
        errores.addLast(error);
        while (errores.size() > MAXIMO) errores.removeFirst();
    }

    public synchronized long desde(Instant desde) {
        return errores.stream().filter(e -> e.cuando().isAfter(desde)).count();
    }

    public synchronized Optional<Error> ultimo() {
        return Optional.ofNullable(errores.peekLast());
    }
}
