package com.erp;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Núcleo da emissão fiscal (desafio 7). Sabe montar um documento com itens e totais e NÃO
 * conhece nenhum país: pede ao {@link LocalizacaoService} a configuração de (país, data da
 * operação), calcula com as alíquotas e casas decimais devolvidas e entrega o documento ao
 * {@link AdaptadorFiscal} indicado na configuração.
 *
 * <p>O documento congela a regra usada (moeda, fuso, versão do esquema, adaptador e a alíquota
 * de cada item), então uma nota emitida não muda quando a configuração muda depois.
 */
@Service
public class DocumentoFiscalService {
    static final int MAX_ITENS = 50;
    private static final String IMPOSTO = "IVA";
    private static final DateTimeFormatter DATA_HORA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final JdbcTemplate db;
    private final LocalizacaoService loc;
    private final RegistroAdaptadoresFiscais adaptadores;

    public DocumentoFiscalService(JdbcTemplate db, LocalizacaoService loc, RegistroAdaptadoresFiscais adaptadores) {
        this.db = db; this.loc = loc; this.adaptadores = adaptadores;
    }

    /** Liga o Row-Level Security das tabelas fiscais para a empresa nesta transação. */
    private void definirEmpresaDaTransacao(int empresa) {
        db.queryForObject("SELECT set_config('app.empresa_id', ?, true)", String.class, String.valueOf(empresa));
    }

    // ------------------------------------------------------------------ emissão
    @Transactional
    public Map<String, Object> emitir(Autorizacao.Contexto c, Map<String, Object> dados) {
        return emitirEm(c.empresaId(), c.usuarioId(), dados, Instant.now());
    }

    /** Emissão em um instante dado (os testes usam para reproduzir 23h30 do dia 30 em UTC-3). */
    @Transactional
    public Map<String, Object> emitirEm(int empresa, Integer usuario, Map<String, Object> dados, Instant instante) {
        definirEmpresaDaTransacao(empresa);
        LocalizacaoService.ContextoEmpresa ctx = loc.daEmpresa(empresa);
        LocalDate dataFiscal = LocalizacaoService.dataFiscal(instante, ctx.fuso());
        ConfigLocal cfg = loc.exigirConfiguracao(ctx.pais().id(), dataFiscal);

        String tipo = Dados.texto(dados, "tipoDocumento", 10, true);
        boolean tipoExiste = loc.tiposDocumento(cfg.paisId()).stream().anyMatch(t -> tipo.equals(t.get("codigo")));
        if (!tipoExiste) throw new IllegalArgumentException("O tipo de documento " + tipo + " não existe para " + cfg.paisNome() + ".");

        String idFiscal = ctx.documento() == null ? "" : ctx.documento().trim();
        if (idFiscal.isEmpty())
            throw new IllegalArgumentException("Informe o " + cfg.tipoIdEmissor() + " da empresa (campo Documento, em Administração > Empresa) antes de emitir.");
        if (cfg.regexIdEmissor() != null && !idFiscal.matches(cfg.regexIdEmissor()))
            throw new IllegalArgumentException("O " + cfg.tipoIdEmissor() + " da empresa (" + idFiscal + ") não está no formato exigido.");

        List<AdaptadorFiscal.Item> itens = calcularItens(dados, cfg, dataFiscal);
        BigDecimal base = itens.stream().map(AdaptadorFiscal.Item::base).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal imposto = itens.stream().map(AdaptadorFiscal.Item::imposto).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = base.add(imposto);

        int id = db.queryForObject("""
                INSERT INTO documentos_fiscais (empresa_id, pais_id, tipo_documento, emitido_em_utc, data_fiscal, fuso_iana,
                       moeda, locale, sistema, versao_esquema, adaptador, total_base, total_imposto, total, status, usuario_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'RASCUNHO', ?)
                RETURNING id
                """, Integer.class, empresa, cfg.paisId(), tipo, Timestamp.from(instante), Date.valueOf(dataFiscal),
                ctx.fuso().getId(), cfg.moeda(), cfg.locale(), cfg.sistema(), cfg.versaoEsquema(), cfg.adaptador(),
                base, imposto, total, usuario);
        for (AdaptadorFiscal.Item i : itens) {
            db.update("""
                    INSERT INTO documento_fiscal_itens (empresa_id, documento_id, item_seq, descricao, quantidade, preco_unitario,
                           imposto, aliquota_codigo, aliquota_percentual, base, valor_imposto)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, empresa, id, i.seq(), i.descricao(), i.quantidade(), i.precoUnitario(), IMPOSTO,
                    i.aliquotaCodigo(), i.aliquotaPercentual(), i.base(), i.imposto());
        }

        AdaptadorFiscal.Documento doc = new AdaptadorFiscal.Documento(id, empresa, cfg.paisId(), tipo, idFiscal, instante,
                dataFiscal, LocalDateTime.ofInstant(instante, ctx.fuso()), cfg.moeda(), base, imposto, total, null, null, itens);
        AdaptadorFiscal.Resultado r = adaptadores.obter(cfg.adaptador()).emitir(doc, cfg);
        db.update("""
                UPDATE documentos_fiscais SET status = ?, numero = ?, codigo_autorizacao = ?, mensagem_autoridade = ?
                 WHERE id = ? AND empresa_id = ?
                """, r.status(), r.numero(), r.codigoAutorizacao(), limitar(r.mensagem(), 300), id, empresa);
        return buscar(empresa, id);
    }

    /**
     * Alíquota e arredondamento vêm da configuração do país na data fiscal. Premissas (a conferir
     * com cada autoridade): preço sem imposto; imposto calculado sobre a base já arredondada.
     */
    private List<AdaptadorFiscal.Item> calcularItens(Map<String, Object> dados, ConfigLocal cfg, LocalDate dataFiscal) {
        if (!(dados.get("itens") instanceof List<?> lista) || lista.isEmpty())
            throw new IllegalArgumentException("Informe ao menos um item.");
        if (lista.size() > MAX_ITENS) throw new IllegalArgumentException("Um documento pode ter até " + MAX_ITENS + " itens.");
        List<AdaptadorFiscal.Item> itens = new ArrayList<>();
        int seq = 0;
        for (Object o : lista) {
            if (!(o instanceof Map<?, ?> bruto)) throw new IllegalArgumentException("Item inválido.");
            @SuppressWarnings("unchecked") Map<String, Object> item = (Map<String, Object>) bruto;
            seq++;
            String descricao = Dados.texto(item, "descricao", 200, true);
            BigDecimal quantidade = Dados.decimal(item, "quantidade", true);
            BigDecimal preco = Dados.decimal(item, "precoUnitario", true);
            String codigo = Dados.texto(item, "aliquotaCodigo", 20, true).toUpperCase(Locale.ROOT);
            if (quantidade.signum() <= 0 || quantidade.scale() > 4 || quantidade.compareTo(new BigDecimal("9999999999")) > 0)
                throw new IllegalArgumentException("Item " + seq + ": quantidade deve ser maior que zero, com até 4 casas decimais.");
            if (preco.signum() < 0 || preco.scale() > 4 || preco.compareTo(new BigDecimal("99999999999999")) > 0)
                throw new IllegalArgumentException("Item " + seq + ": preço unitário inválido.");
            BigDecimal pct = loc.aliquota(cfg.paisId(), IMPOSTO, codigo, dataFiscal).orElseThrow(() -> new IllegalArgumentException(
                    "Alíquota " + codigo + " sem vigência em " + dataFiscal + " para " + cfg.paisNome() + "."));
            BigDecimal base = quantidade.multiply(preco).setScale(cfg.casasDecimais(), RoundingMode.HALF_UP);
            BigDecimal imposto = base.multiply(pct).setScale(cfg.casasDecimais(), RoundingMode.HALF_UP);
            itens.add(new AdaptadorFiscal.Item(seq, descricao, quantidade, preco, codigo, pct, base, imposto));
        }
        return itens;
    }

    // ------------------------------------------------------------------ cancelamento
    @Transactional
    public Map<String, Object> cancelar(Autorizacao.Contexto c, int id) { return cancelarEm(c.empresaId(), id, Instant.now()); }

    /** Cancela respeitando o prazo do país vigente na data fiscal do documento (ex.: 48 h no Paraguai). */
    @Transactional
    public Map<String, Object> cancelarEm(int empresa, int id, Instant agora) {
        definirEmpresaDaTransacao(empresa);
        List<Map<String, Object>> r = db.queryForList("""
                SELECT pais_id, tipo_documento, numero, codigo_autorizacao, emitido_em_utc, data_fiscal, fuso_iana, moeda,
                       adaptador, total_base, total_imposto, total, status
                  FROM documentos_fiscais WHERE id = ? AND empresa_id = ? FOR UPDATE
                """, id, empresa);
        if (r.isEmpty()) throw new NaoEncontradoException("Documento fiscal não encontrado.");
        Map<String, Object> d = r.get(0);
        String status = (String) d.get("status");
        if (!"AUTORIZADO".equals(status) && !"PENDENTE".equals(status))
            throw new IllegalArgumentException("Só é possível cancelar documento autorizado (situação atual: " + status + ").");

        String pais = (String) d.get("pais_id");
        LocalDate dataFiscal = ((Date) d.get("data_fiscal")).toLocalDate();
        ConfigLocal cfg = loc.exigirConfiguracao(pais, dataFiscal);
        Instant emitido = ((Timestamp) d.get("emitido_em_utc")).toInstant();
        ZoneId fuso = ZoneId.of((String) d.get("fuso_iana"));
        if (cfg.prazoCancelamentoHoras() != null && agora.isAfter(emitido.plus(Duration.ofHours(cfg.prazoCancelamentoHoras()))))
            throw new IllegalArgumentException("O prazo de cancelamento de " + cfg.prazoCancelamentoHoras() + " h em "
                    + cfg.paisNome() + " já terminou (emitido em " + LocalDateTime.ofInstant(emitido, fuso).format(DATA_HORA_BR) + ").");

        AdaptadorFiscal.Documento doc = new AdaptadorFiscal.Documento(id, empresa, pais, (String) d.get("tipo_documento"), null,
                emitido, dataFiscal, LocalDateTime.ofInstant(emitido, fuso), (String) d.get("moeda"),
                (BigDecimal) d.get("total_base"), (BigDecimal) d.get("total_imposto"), (BigDecimal) d.get("total"),
                (String) d.get("numero"), (String) d.get("codigo_autorizacao"), List.of());
        // O adaptador é o congelado na emissão, não o da configuração atual.
        AdaptadorFiscal.Resultado res = adaptadores.obter((String) d.get("adaptador")).cancelar(doc, cfg);
        if (!"CANCELADO".equals(res.status()))
            throw new IllegalArgumentException("A autoridade recusou o cancelamento: " + res.mensagem());
        int n = db.update("""
                UPDATE documentos_fiscais SET status = 'CANCELADO', cancelado_em = ?, mensagem_autoridade = ?
                 WHERE id = ? AND empresa_id = ? AND status IN ('AUTORIZADO','PENDENTE')
                """, Timestamp.from(agora), limitar(res.mensagem(), 300), id, empresa);
        if (n == 0) throw new IllegalArgumentException("O documento já foi cancelado.");
        return buscar(empresa, id);
    }

    // ------------------------------------------------------------------ consulta
    public List<Map<String, Object>> listar(int empresa) {
        List<Map<String, Object>> docs = db.queryForList(SELECT_DOCUMENTO + " WHERE d.empresa_id = ? ORDER BY d.emitido_em_utc DESC, d.id DESC LIMIT 200", empresa);
        docs.forEach(this::completar);
        return docs;
    }

    public Map<String, Object> buscar(int empresa, int id) {
        List<Map<String, Object>> r = db.queryForList(SELECT_DOCUMENTO + " WHERE d.id = ? AND d.empresa_id = ?", id, empresa);
        if (r.isEmpty()) throw new NaoEncontradoException("Documento fiscal não encontrado.");
        Map<String, Object> d = completar(r.get(0));
        d.put("itens", db.queryForList("""
                SELECT item_seq AS seq, descricao, quantidade, preco_unitario AS "precoUnitario", imposto,
                       aliquota_codigo AS "aliquotaCodigo", aliquota_percentual AS "aliquotaPercentual",
                       base, valor_imposto AS "valorImposto"
                  FROM documento_fiscal_itens WHERE empresa_id = ? AND documento_id = ? ORDER BY item_seq
                """, empresa, id));
        d.put("textos", loc.textos((String) d.get("locale")));
        return d;
    }

    private static final String SELECT_DOCUMENTO = """
            SELECT d.id, d.pais_id AS "paisId", p.nome AS "paisNome", d.tipo_documento AS "tipoDocumento", t.nome AS "tipoNome",
                   d.numero, d.codigo_autorizacao AS "codigoAutorizacao", d.emitido_em_utc AS "emitidoEmUtc",
                   d.data_fiscal AS "dataFiscal", d.fuso_iana AS "fusoIana", d.moeda, m.casas_decimais AS "casasDecimais",
                   m.simbolo AS "simboloMoeda", d.locale, d.sistema, d.versao_esquema AS "versaoEsquema", d.adaptador,
                   d.total_base AS "totalBase", d.total_imposto AS "totalImposto", d.total, d.status,
                   d.mensagem_autoridade AS "mensagemAutoridade", d.cancelado_em AS "canceladoEm"
              FROM documentos_fiscais d
              JOIN paises p ON p.id = d.pais_id
              JOIN moedas m ON m.codigo = d.moeda
              JOIN tipos_documento_fiscal t ON t.pais_id = d.pais_id AND t.codigo_autoridade = d.tipo_documento
            """;

    /** Hora local calculada só na leitura: o banco guarda o instante em UTC e o fuso usado. */
    private Map<String, Object> completar(Map<String, Object> d) {
        Object bruto = d.get("emitidoEmUtc");
        Instant instante = bruto instanceof Timestamp ts ? ts.toInstant()
                : bruto instanceof OffsetDateTime odt ? odt.toInstant() : null;
        if (instante != null) {
            d.put("emitidoEmUtc", instante.toString());
            d.put("horaLocal", LocalDateTime.ofInstant(instante, ZoneId.of((String) d.get("fusoIana"))).toString());
        }
        Object cancelado = d.get("canceladoEm");
        if (cancelado instanceof Timestamp ts) d.put("canceladoEm", ts.toInstant().toString());
        else if (cancelado instanceof OffsetDateTime odt) d.put("canceladoEm", odt.toInstant().toString());
        return d;
    }

    private static String limitar(String texto, int max) {
        return texto == null || texto.length() <= max ? texto : texto.substring(0, max);
    }
}
