package com.erp;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuração fiscal de um país em uma data (linha vigente de {@code configuracoes_fiscais}
 * somada ao catálogo de {@code paises} e {@code moedas}).
 *
 * <p>É o único "conhecimento de país" que o núcleo do ERP recebe: alíquotas, moeda, casas
 * decimais, fuso, idioma e o nome do adaptador vêm daqui, nunca de um {@code if (pais == ...)}.
 */
public record ConfigLocal(
        String paisId, String paisNome, String autoridade,
        String moeda, int casasDecimais, String simboloMoeda,
        String locale, String fusoIana,
        LocalDate vigenciaInicio, LocalDate vigenciaFim,
        String sistema, String modeloAutorizacao,
        String tipoIdEmissor, String regexIdEmissor,
        Integer prazoTransmissaoHoras, Integer prazoCancelamentoHoras, Integer prazoCancelamentoHorasSimples,
        Integer retencaoAnos, String formatoDataXml, String versaoEsquema,
        String adaptador, boolean confirmado) {

    /**
     * Formata uma data/hora no formato exigido pela autoridade (coluna {@code formato_data_xml}),
     * escrito na planilha como AAAAMMDD, AAAA-MM-DD ou AAAA-MM-DDThh:mm:ss.
     */
    public String formatarDataXml(LocalDateTime valor) {
        String padrao = formatoDataXml
                .replace("AAAA", "yyyy").replace("DD", "dd").replace("hh", "HH")
                .replace("T", "'T'");
        return valor.format(DateTimeFormatter.ofPattern(padrao));
    }

    public Map<String, Object> paraMapa() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paisId", paisId); m.put("paisNome", paisNome); m.put("autoridade", autoridade);
        m.put("moeda", moeda); m.put("casasDecimais", casasDecimais); m.put("simboloMoeda", simboloMoeda);
        m.put("locale", locale); m.put("fusoIana", fusoIana);
        m.put("vigenciaInicio", vigenciaInicio); m.put("vigenciaFim", vigenciaFim);
        m.put("sistema", sistema); m.put("modeloAutorizacao", modeloAutorizacao);
        m.put("tipoIdEmissor", tipoIdEmissor); m.put("regexIdEmissor", regexIdEmissor);
        m.put("prazoTransmissaoHoras", prazoTransmissaoHoras); m.put("prazoCancelamentoHoras", prazoCancelamentoHoras);
        m.put("prazoCancelamentoHorasSimples", prazoCancelamentoHorasSimples); m.put("retencaoAnos", retencaoAnos);
        m.put("formatoDataXml", formatoDataXml); m.put("versaoEsquema", versaoEsquema);
        m.put("adaptador", adaptador); m.put("confirmado", confirmado);
        return m;
    }
}
