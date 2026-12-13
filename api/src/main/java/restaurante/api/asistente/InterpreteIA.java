package restaurante.api.asistente;

import java.util.List;

/**
 * Traduce una frase a acciones. Es una interfaz para que los tests usen una
 * implementación falsa: así las pruebas no llaman a la API ni gastan saldo.
 */
public interface InterpreteIA {

    /** Un intercambio anterior: lo que dijo el usuario y un resumen, escrito por el código, de lo que pasó. */
    record Turno(String usuario, String resultado) {}

    /** @param dev si quien pregunta es DEV: solo entonces se ofrecen las herramientas de desarrollo. */
    Interpretacion interpretar(String texto, List<Turno> historial, List<String> categorias, boolean dev);
}
