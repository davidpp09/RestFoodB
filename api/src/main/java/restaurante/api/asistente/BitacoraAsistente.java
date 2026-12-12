package restaurante.api.asistente;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import restaurante.api.usuario.Usuario;

import java.time.LocalDateTime;

/** Una fila por cada frase, confirmación o cancelación del asistente. */
@Entity
@Table(name = "asistente_bitacora")
@Getter
@NoArgsConstructor
public class BitacoraAsistente {

    public enum Tipo { MENSAJE, CONFIRMACION, CANCELACION }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_bitacora") private Long id;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "id_usuario", nullable = false) private Usuario usuario;
    @Column(nullable = false) private LocalDateTime fecha;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Tipo tipo;
    @Column(length = 500) private String texto;
    @Column(columnDefinition = "TEXT") private String acciones;
    @Column(length = 500) private String resultado;
    @Column(name = "tokens_entrada") private Integer tokensEntrada;
    @Column(name = "tokens_salida") private Integer tokensSalida;

    public BitacoraAsistente(Usuario usuario, Tipo tipo, String texto, String acciones, String resultado,
                             Integer tokensEntrada, Integer tokensSalida) {
        this.usuario = usuario;
        // Hora local, como historial_precios: el conector la convierte a UTC al guardar.
        this.fecha = LocalDateTime.now();
        this.tipo = tipo;
        this.texto = recortar(texto);
        this.acciones = acciones;
        this.resultado = recortar(resultado);
        this.tokensEntrada = tokensEntrada;
        this.tokensSalida = tokensSalida;
    }

    private static String recortar(String s) { return s == null || s.length() <= 500 ? s : s.substring(0, 497) + "..."; }
}
