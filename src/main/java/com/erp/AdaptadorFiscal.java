package com.erp;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Padrão Strategy do desafio 7: o que é VALOR (alíquota, prazo, casas decimais, regex) fica em
 * tabela; o que é LÓGICA DIFERENTE (falar com WSFE, CFE ou SIFEN: assinar, transmitir, tratar
 * rejeição) fica em um adaptador. A coluna {@code configuracoes_fiscais.adaptador} diz qual usar
 * e o {@link RegistroAdaptadoresFiscais} mapeia esse texto para o componente.
 *
 * <p>Para um país novo: crie um {@code @Component} que implemente esta interface e insira as
 * linhas de configuração. O núcleo ({@link DocumentoFiscalService}) não muda.
 */
public interface AdaptadorFiscal {

    /** Nome gravado na coluna {@code adaptador}. */
    String nome();

    Resultado emitir(Documento documento, ConfigLocal cfg);

    Resultado cancelar(Documento documento, ConfigLocal cfg);

    /** Documento já calculado pelo núcleo, pronto para a autoridade. */
    record Documento(int id, int empresaId, String paisId, String tipoDocumento, String idFiscalEmissor,
                     Instant emitidoEmUtc, LocalDate dataFiscal, LocalDateTime horaLocal, String moeda,
                     BigDecimal totalBase, BigDecimal totalImposto, BigDecimal total,
                     String numero, String codigoAutorizacao, List<Item> itens) {}

    record Item(int seq, String descricao, BigDecimal quantidade, BigDecimal precoUnitario,
                String aliquotaCodigo, BigDecimal aliquotaPercentual, BigDecimal base, BigDecimal imposto) {}

    /** Resposta da autoridade. {@code status}: AUTORIZADO, PENDENTE, REJEITADO ou CANCELADO. */
    record Resultado(String status, String numero, String codigoAutorizacao, String mensagem) {
        public static Resultado autorizado(String numero, String codigo, String mensagem) {
            return new Resultado("AUTORIZADO", numero, codigo, mensagem);
        }
        public static Resultado rejeitado(String mensagem) { return new Resultado("REJEITADO", null, null, mensagem); }
        public static Resultado cancelado(String mensagem) { return new Resultado("CANCELADO", null, null, mensagem); }
    }
}
