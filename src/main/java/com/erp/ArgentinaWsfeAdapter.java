package com.erp;

import org.springframework.stereotype.Component;

/**
 * Argentina, ARCA / WSFE (autorização prévia em tempo real). SIMULADO: devolve na hora um CAE
 * de 14 dígitos com vencimento em 10 dias, no formato de data do XML configurado (AAAAMMDD).
 * A versão real assina com o certificado da empresa e chama FECAESolicitar.
 */
@Component
public class ArgentinaWsfeAdapter extends AdaptadorFiscalSimulado {
    @Override public String nome() { return "ArgentinaWsfeAdapter"; }

    @Override
    public Resultado emitir(Documento d, ConfigLocal cfg) {
        String numero = String.format("00001-%08d", d.id());
        String cae = digitos(d, 14);
        String vencimento = cfg.formatarDataXml(d.dataFiscal().plusDays(10).atStartOfDay());
        return Resultado.autorizado(numero, cae,
                "Simulação WSFE: CAE " + cae + " com vencimento " + vencimento + " (" + cfg.formatoDataXml() + ").");
    }
}
