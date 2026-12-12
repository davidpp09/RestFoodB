package restaurante.api.asistente;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;

public interface BitacoraAsistenteRepository extends JpaRepository<BitacoraAsistente, Long> {
    long countByTipoAndFechaAfter(BitacoraAsistente.Tipo tipo, LocalDateTime desde);
}
