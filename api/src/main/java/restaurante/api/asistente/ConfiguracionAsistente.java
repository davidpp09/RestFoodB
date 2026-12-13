package restaurante.api.asistente;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import restaurante.api.infra.errores.ValidacionException;

import java.time.Duration;

@Configuration
public class ConfiguracionAsistente {

    /**
     * Sin llave el backend arranca igual (el resto del sistema no depende del
     * asistente) y el asistente responde que no está configurado.
     * La llave vive en /etc/restfood/backend.env, nunca en el repo.
     */
    @Bean
    InterpreteIA interpreteIA(@Value("${ANTHROPIC_API_KEY:}") String llave,
                              @Value("${asistente.modelo:claude-haiku-5-5}") String modelo) {
        if (llave.isBlank()) {
            return (texto, historial, categorias, dev) -> {
                throw new ValidacionException("El asistente no está configurado: falta ANTHROPIC_API_KEY en el servidor");
            };
        }
        var cliente = AnthropicOkHttpClient.builder()
                .apiKey(llave)
                .timeout(Duration.ofSeconds(30))
                .maxRetries(2)
                .build();
        return new InterpreteClaude(cliente, modelo);
    }
}
