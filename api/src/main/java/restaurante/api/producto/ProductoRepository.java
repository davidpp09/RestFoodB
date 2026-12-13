package restaurante.api.producto;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProductoRepository extends JpaRepository<Producto,Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from producto p where p.id_productos = :id")
    Optional<Producto> buscarParaEditar(Long id);


    @Query("SELECT p FROM producto p JOIN FETCH p.categoria WHERE p.eliminado = false")
    List<Producto> findAllWithCategoria();

    /** Los quitados de la carta (borrado suave), para poder reactivarlos. */
    @Query("SELECT p FROM producto p JOIN FETCH p.categoria WHERE p.eliminado = true")
    List<Producto> findEliminadosWithCategoria();

    @Query("SELECT COUNT(p) FROM producto p WHERE p.categoria.id_categorias = :categoriaId AND p.disponibilidad = true AND p.eliminado = false")
    long countActivosPorCategoria(@Param("categoriaId") Long categoriaId);

    Optional<Producto> findByNombre(String nombre);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from producto p where p.nombre = :nombre")
    Optional<Producto> buscarPorNombreParaEditar(String nombre);

    /**
     * Los platillos que hoy forman el menú del día, ya ordenados como salen en el
     * PDF: por precio de menor a mayor. El nombre desempata para que dos platillos
     * al mismo precio siempre salgan en el mismo orden (si no, el PDF cambiaría
     * solo entre una descarga y otra).
     * El LIKE cubre 'Comida del dia' y 'Comida del día'.
     */
    @Query("""
            SELECT p FROM producto p JOIN FETCH p.categoria c
            WHERE p.disponibilidad = true AND p.eliminado = false
              AND c.nombre LIKE 'Comida del d%a'
            ORDER BY p.precio_comida ASC, p.nombre ASC
            """)
    List<Producto> findActivosDelDia();

    @Modifying
    @Query("UPDATE producto p SET p.disponibilidad = false WHERE p.categoria.id_categorias = :categoriaId")
    void desactivarPorCategoria(@Param("categoriaId") Long categoriaId);
}
