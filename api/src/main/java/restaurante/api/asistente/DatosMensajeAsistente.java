package restaurante.api.asistente;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DatosMensajeAsistente(
        @NotBlank(message = "Di o escribe una orden")
        @Size(max = 500, message = "La orden es demasiado larga (máximo 500 caracteres)")
        String texto) {}
