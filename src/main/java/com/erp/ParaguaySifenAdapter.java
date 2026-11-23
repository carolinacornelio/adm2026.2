package com.erp;

import org.springframework.stereotype.Component;

/**
 * Paraguai, DNIT / SIFEN (modelo diferido). SIMULADO: gera o CDC de 44 dígitos e aprova o
 * documento assinado, lembrando o prazo de transmissão configurado. A versão real monta o DE,
 * assina, envia ao SIFEN e gera o KuDE.
 */
@Component
public class ParaguaySifenAdapter extends AdaptadorFiscalSimulado {
    @Override public String nome() { return "ParaguaySifenAdapter"; }

    @Override
    public Resultado emitir(Documento d, ConfigLocal cfg) {
        String numero = String.format("001-001-%07d", d.id());
        String cdc = digitos(d, 44);
        String prazo = cfg.prazoTransmissaoHoras() == null ? "no prazo da DNIT" : "em até " + cfg.prazoTransmissaoHoras() + " h";
        return Resultado.autorizado(numero, cdc,
                "Simulação SIFEN (modelo diferido): CDC gerado, transmissão ao SIFEN " + prazo
                        + ". Data/hora de emissão " + cfg.formatarDataXml(d.horaLocal()) + ".");
    }
}
