-- Asistente de voz (ADMIN y DEV).
--
-- 1) El historial de precios acepta un origen nuevo, ASISTENTE, para distinguir
--    los cambios que se confirmaron desde el asistente de los de la carta o el menú.
ALTER TABLE historial_precios DROP CHECK ck_historial_origen;
ALTER TABLE historial_precios
    ADD CONSTRAINT ck_historial_origen CHECK (origen IN ('CARTA', 'DIA', 'MENU', 'ASISTENTE'));

-- 2) Bitácora: cada frase que se le dice al asistente y cada confirmación.
--    Sirve para auditar qué entendió el modelo, qué se aplicó y cuánto costó,
--    y para el tope diario de mensajes (se cuentan las filas de tipo MENSAJE).
CREATE TABLE asistente_bitacora (
    id_bitacora    BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    id_usuario     BIGINT NOT NULL,
    fecha          DATETIME(6) NOT NULL,
    tipo           VARCHAR(20) NOT NULL,
    texto          VARCHAR(500),
    acciones       TEXT,
    resultado      VARCHAR(500),
    tokens_entrada INT,
    tokens_salida  INT,
    CONSTRAINT fk_bitacora_usuario FOREIGN KEY (id_usuario) REFERENCES usuarios(id_usuarios),
    CONSTRAINT ck_bitacora_tipo CHECK (tipo IN ('MENSAJE', 'CONFIRMACION', 'CANCELACION')),
    INDEX idx_bitacora_tipo_fecha (tipo, fecha)
);
