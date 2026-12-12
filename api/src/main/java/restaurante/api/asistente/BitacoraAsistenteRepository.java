package restaurante.api.asistente;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface BitacoraAsistenteRepository extends JpaRepository<BitacoraAsistente, Long> {
    long countByTipoAndFechaAfter(BitacoraAsistente.Tipo tipo, LocalDateTime desde);

    @Query("select coalesce(sum(b.tokensEntrada), 0), coalesce(sum(b.tokensSalida), 0) from BitacoraAsistente b where b.fecha >= :desde")
    List<Object[]> sumasDesde(LocalDateTime desde);

    /** [tokens de entrada, tokens de salida] desde una fecha. */
    default long[] sumarTokensDesde(LocalDateTime desde) {
        var fila = sumasDesde(desde).get(0);
        return new long[]{((Number) fila[0]).longValue(), ((Number) fila[1]).longValue()};
    }
}
