package com.erp;

import org.springframework.stereotype.Component;

/**
 * Uruguai, DGI / CFE (comprovante validado pela DGI). SIMULADO: numera na série A, informa a
 * faixa de CAE autorizada e a versão do esquema configurada. A versão real assina o XML do CFE
 * e envia ao serviço da DGI.
 */
@Component
public class UruguayCfeAdapter extends AdaptadorFiscalSimulado {
    @Override public String nome() { return "UruguayCfeAdapter"; }

    @Override
    public Resultado emitir(Documento d, ConfigLocal cfg) {
        String numero = String.format("A-%07d", d.id());
        String cae = digitos(d, 11);
        return Resultado.autorizado(numero, cae,
                "Simulação CFE " + (cfg.versaoEsquema() == null ? "" : "v" + cfg.versaoEsquema() + " ")
                        + "validado: CAE " + cae + ", faixa 1-9999999, emitido em "
                        + cfg.formatarDataXml(d.horaLocal()) + ".");
    }
}
