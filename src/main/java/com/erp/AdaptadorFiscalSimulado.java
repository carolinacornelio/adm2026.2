package com.erp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Base dos adaptadores SIMULADOS (sem certificado nem chamada real à autoridade). Geram
 * identificadores no formato de cada país, sempre iguais para o mesmo documento, para que a
 * tela e os testes funcionem antes da integração real com WSFE, CFE e SIFEN.
 */
abstract class AdaptadorFiscalSimulado implements AdaptadorFiscal {

    /** Sequência de dígitos determinística derivada do documento (não é um código oficial). */
    static String digitos(Documento d, int tamanho) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(
                    (d.paisId() + "|" + d.empresaId() + "|" + d.id() + "|" + d.emitidoEmUtc()).getBytes(StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder();
            for (int i = 0; s.length() < tamanho; i++) s.append(Math.floorMod(hash[i % hash.length] + i, 10));
            return s.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public Resultado cancelar(Documento d, ConfigLocal cfg) {
        return Resultado.cancelado("Cancelamento registrado (simulação " + cfg.sistema() + ") para o documento " + d.numero() + ".");
    }
}
