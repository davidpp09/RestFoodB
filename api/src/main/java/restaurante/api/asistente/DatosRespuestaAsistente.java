package restaurante.api.asistente;

import java.util.List;

/** Las tarjetas de la respuesta y el saldo actualizado, para mover la barra sin otra petición. */
public record DatosRespuestaAsistente(List<Tarjeta> tarjetas, SaldoAsistente.DatosSaldo saldo) {}
