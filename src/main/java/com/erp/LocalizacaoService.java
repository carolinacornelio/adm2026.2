package com.erp;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Serviço de localização (desafio 7): devolve ao núcleo do ERP tudo o que muda de um país
 * para outro (alíquotas, moeda e casas decimais, fuso, textos de interface e o adaptador
 * fiscal), lendo as tabelas de configuração com vigência.
 *
 * <p>Nenhuma regra de país fica no código: para um país novo basta inserir linhas de
 * configuração e, se a autoridade usar outro protocolo, registrar um {@link AdaptadorFiscal}.
 * As consultas ficam em cache por (país, data) por alguns minutos; {@link #limparCache()}
 * força a releitura depois de uma mudança de configuração.
 */
@Service
public class LocalizacaoService {
    /** Idioma usado quando a tradução não existe nem para o locale nem para a língua. */
    public static final String LOCALE_PADRAO = "pt-BR";
    static final Duration VALIDADE_CACHE = Duration.ofMinutes(5);
    private static final int LIMITE_CACHE = 2000;
    private static final DateTimeFormatter DATA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** País do catálogo global (sem regra fiscal). */
    public record Pais(String id, String nome, String autoridade, String moeda, int casasDecimais,
                       String simboloMoeda, String locale, String fusoIana) {
        Map<String, Object> paraMapa() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("nome", nome); m.put("autoridade", autoridade); m.put("moeda", moeda);
            m.put("casasDecimais", casasDecimais); m.put("simboloMoeda", simboloMoeda);
            m.put("locale", locale); m.put("fusoIana", fusoIana);
            return m;
        }
    }

    /** País, fuso e idioma efetivos de uma empresa (com as exceções opcionais da empresa/usuário). */
    public record ContextoEmpresa(int empresaId, Pais pais, ZoneId fuso, boolean fusoProprio, String locale, String documento) {}

    private record Entrada<T>(T valor, long expiraEm) {}

    private final JdbcTemplate db;
    private final Map<String, Entrada<Object>> cache = new ConcurrentHashMap<>();

    public LocalizacaoService(JdbcTemplate db) { this.db = db; }

    // ------------------------------------------------------------------ cache
    @SuppressWarnings("unchecked")
    private <T> T emCache(String chave, Supplier<T> carregar) {
        long agora = System.nanoTime();
        Entrada<Object> e = cache.get(chave);
        if (e != null && e.expiraEm() - agora > 0) return (T) e.valor();
        T valor = carregar.get();
        if (cache.size() >= LIMITE_CACHE) cache.clear();
        cache.put(chave, new Entrada<>(valor, agora + VALIDADE_CACHE.toNanos()));
        return valor;
    }

    /** Descarta o cache; use depois de alterar configuração, alíquota ou tradução no banco. */
    public void limparCache() { cache.clear(); }

    // ------------------------------------------------------------------ catálogo
    public List<Pais> paises() {
        return emCache("paises", () -> db.query("""
                SELECT p.id, p.nome, p.autoridade, p.moeda_padrao, m.casas_decimais, m.simbolo, p.locale_padrao, p.fuso_iana
                  FROM paises p JOIN moedas m ON m.codigo = p.moeda_padrao
                 ORDER BY p.nome
                """, (rs, i) -> new Pais(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getInt(5), rs.getString(6), rs.getString(7), rs.getString(8))));
    }

    public Pais pais(String id) {
        String codigo = id == null ? "" : id.trim().toUpperCase(Locale.ROOT);
        return paises().stream().filter(p -> p.id().equals(codigo)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("País não cadastrado: " + id));
    }

    // ------------------------------------------------------------------ configuração fiscal
    /** Configuração fiscal vigente do país na data; vazio se o país não tiver regra fiscal nessa data. */
    public Optional<ConfigLocal> configuracao(String paisId, LocalDate data) {
        Pais p = pais(paisId);
        return emCache("cfg|" + p.id() + "|" + data, () -> db.query("""
                SELECT vigencia_inicio, vigencia_fim, sistema, modelo_autorizacao, tipo_id_emissor, regex_id_emissor,
                       prazo_transmissao_horas, prazo_cancelamento_horas, prazo_cancelamento_horas_simples,
                       retencao_anos, formato_data_xml, versao_esquema, adaptador, confirmado
                  FROM configuracoes_fiscais
                 WHERE pais_id = ? AND vigencia_inicio <= ? AND (vigencia_fim IS NULL OR ? < vigencia_fim)
                """, (rs, i) -> new ConfigLocal(p.id(), p.nome(), p.autoridade(), p.moeda(), p.casasDecimais(),
                p.simboloMoeda(), p.locale(), p.fusoIana(),
                rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                (Integer) rs.getObject(7), (Integer) rs.getObject(8), (Integer) rs.getObject(9),
                rs.getObject(10) == null ? null : rs.getInt(10), rs.getString(11), rs.getString(12),
                rs.getString(13), rs.getBoolean(14)), p.id(), Date.valueOf(data), Date.valueOf(data))
                .stream().findFirst());
    }

    public ConfigLocal exigirConfiguracao(String paisId, LocalDate data) {
        return configuracao(paisId, data).orElseThrow(() -> new IllegalArgumentException(
                "Não há configuração fiscal vigente para " + pais(paisId).nome() + " em " + data.format(DATA_BR) + "."));
    }

    /** Alíquota (fração: 0,21 = 21%) vigente na data; vazio se não houver vigência. */
    public Optional<BigDecimal> aliquota(String paisId, String imposto, String codigo, LocalDate data) {
        String chave = "aliq|" + paisId + "|" + imposto + "|" + codigo + "|" + data;
        return emCache(chave, () -> db.queryForList("""
                SELECT percentual FROM aliquotas_imposto
                 WHERE pais_id = ? AND imposto = ? AND codigo = ?
                   AND vigencia_inicio <= ? AND (vigencia_fim IS NULL OR ? < vigencia_fim)
                """, BigDecimal.class, paisId, imposto, codigo, Date.valueOf(data), Date.valueOf(data)).stream().findFirst());
    }

    public List<Map<String, Object>> aliquotasVigentes(String paisId, LocalDate data) {
        return emCache("aliqs|" + paisId + "|" + data, () -> db.queryForList("""
                SELECT imposto, codigo, percentual, vigencia_inicio AS "vigenciaInicio", vigencia_fim AS "vigenciaFim", confirmado
                  FROM aliquotas_imposto
                 WHERE pais_id = ? AND vigencia_inicio <= ? AND (vigencia_fim IS NULL OR ? < vigencia_fim)
                 ORDER BY imposto, percentual DESC, codigo
                """, paisId, Date.valueOf(data), Date.valueOf(data)));
    }

    public List<Map<String, Object>> tiposDocumento(String paisId) {
        return emCache("tipos|" + paisId, () -> db.queryForList("""
                SELECT codigo_autoridade AS codigo, nome, discrimina_imposto AS "discriminaImposto",
                       exige_receptor_identificado AS "exigeReceptorIdentificado", confirmado
                  FROM tipos_documento_fiscal WHERE pais_id = ? ORDER BY codigo_autoridade
                """, paisId));
    }

    /** Campos que o documento precisa levar na data (o tipo específico ou 'todos'). */
    public List<String> camposObrigatorios(String paisId, String tipoDocumento, LocalDate data) {
        return emCache("campos|" + paisId + "|" + tipoDocumento + "|" + data, () -> db.queryForList("""
                SELECT DISTINCT campo FROM campos_obrigatorios
                 WHERE pais_id = ? AND tipo_documento IN (?, 'todos')
                   AND vigencia_inicio <= ? AND (vigencia_fim IS NULL OR ? < vigencia_fim)
                 ORDER BY campo
                """, String.class, paisId, tipoDocumento, Date.valueOf(data), Date.valueOf(data)));
    }

    /** Tudo o que ainda veio só da planilha e precisa de validação oficial (equivale às células amarelas). */
    public List<Map<String, Object>> pendencias() {
        return db.queryForList("""
                SELECT 'configuracoes_fiscais' AS tabela, pais_id AS "paisId", sistema AS item FROM configuracoes_fiscais WHERE NOT confirmado
                UNION ALL
                SELECT 'aliquotas_imposto', pais_id, imposto || ' ' || codigo FROM aliquotas_imposto WHERE NOT confirmado
                UNION ALL
                SELECT 'tipos_documento_fiscal', pais_id, nome FROM tipos_documento_fiscal WHERE NOT confirmado
                ORDER BY 1, 2, 3
                """);
    }

    // ------------------------------------------------------------------ idioma
    private Map<String, String> todasTraducoes() {
        return emCache("traducoes", () -> {
            Map<String, String> m = new HashMap<>();
            db.query("SELECT chave, locale, texto FROM traducoes", rs -> { m.put(rs.getString(1) + "|" + rs.getString(2), rs.getString(3)); });
            return m;
        });
    }

    /** Texto de interface com fallback: locale exato (es-PY), depois o idioma (es), depois pt-BR; sem tradução, a própria chave. */
    public String texto(String chave, String locale) {
        Map<String, String> t = todasTraducoes();
        for (String l : cadeiaDeLocales(locale)) {
            String v = t.get(chave + "|" + l);
            if (v != null) return v;
        }
        return chave;
    }

    /** Todos os textos de interface resolvidos para o locale (chave -> texto). */
    public Map<String, String> textos(String locale) {
        Map<String, String> r = new TreeMap<>();
        todasTraducoes().keySet().stream().map(k -> k.substring(0, k.indexOf('|'))).distinct()
                .forEach(chave -> r.put(chave, texto(chave, locale)));
        return r;
    }

    static List<String> cadeiaDeLocales(String locale) {
        List<String> cadeia = new ArrayList<>();
        if (locale != null && !locale.isBlank()) {
            String l = locale.trim().replace('_', '-');
            cadeia.add(l);
            int hifen = l.indexOf('-');
            if (hifen > 0) cadeia.add(l.substring(0, hifen));
        }
        cadeia.add(LOCALE_PADRAO);
        return cadeia;
    }

    // ------------------------------------------------------------------ empresa
    public ContextoEmpresa daEmpresa(int empresaId) { return daEmpresa(empresaId, null); }

    /** País da empresa, fuso (o da empresa ou o do país) e idioma (o do usuário ou o do país). */
    public ContextoEmpresa daEmpresa(int empresaId, Integer usuarioId) {
        List<Map<String, Object>> r = db.queryForList(
                "SELECT pais_id, fuso_iana, documento FROM empresas WHERE id = ?", empresaId);
        if (r.isEmpty()) throw new NaoEncontradoException("Empresa não encontrada.");
        Pais p = pais((String) r.get(0).get("pais_id"));
        String fusoProprio = (String) r.get(0).get("fuso_iana");
        String locale = p.locale();
        if (usuarioId != null) {
            String doUsuario = db.queryForList("SELECT locale FROM usuarios WHERE id = ? AND empresa_id = ?", String.class, usuarioId, empresaId)
                    .stream().filter(Objects::nonNull).findFirst().orElse(null);
            if (doUsuario != null && !doUsuario.isBlank()) locale = doUsuario;
        }
        return new ContextoEmpresa(empresaId, p, ZoneId.of(fusoProprio == null ? p.fusoIana() : fusoProprio),
                fusoProprio != null, locale, (String) r.get(0).get("documento"));
    }

    /** O mesmo instante vira a data do período fiscal no fuso do emissor (23h30 do dia 30 em Assunção é dia 30, não 1º). */
    public static LocalDate dataFiscal(Instant instante, ZoneId fuso) { return instante.atZone(fuso).toLocalDate(); }

    /** Muda o país (e, opcionalmente, o fuso próprio) da empresa. Documentos já emitidos não mudam. */
    public void alterarPaisDaEmpresa(int empresaId, Map<String, Object> dados) {
        Pais p = pais(Dados.texto(dados, "paisId", 2, true));
        String fuso = Dados.texto(dados, "fusoIana", 60, false);
        if (!fuso.isEmpty()) {
            try { ZoneId.of(fuso); }
            catch (DateTimeException e) { throw new IllegalArgumentException("Fuso horário inválido: " + fuso + ". Use um nome IANA, como America/Asuncion."); }
        }
        int n = db.update("UPDATE empresas SET pais_id = ?, fuso_iana = ?, updated_at = NOW() WHERE id = ?",
                p.id(), fuso.isEmpty() ? null : fuso, empresaId);
        if (n == 0) throw new NaoEncontradoException("Empresa não encontrada.");
    }

    /** Visão completa da localização da empresa para a tela: país, regra vigente hoje, hora local e textos. */
    public Map<String, Object> visaoDaEmpresa(int empresaId, Integer usuarioId, Instant agora) {
        ContextoEmpresa c = daEmpresa(empresaId, usuarioId);
        LocalDate hoje = dataFiscal(agora, c.fuso());
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("pais", c.pais().paraMapa());
        v.put("fusoIana", c.fuso().getId());
        v.put("fusoProprio", c.fusoProprio());
        v.put("locale", c.locale());
        v.put("documentoEmpresa", c.documento());
        Map<String, Object> relogio = new LinkedHashMap<>();
        relogio.put("utc", agora.toString());
        relogio.put("horaLocal", LocalDateTime.ofInstant(agora, c.fuso()).withNano(0).toString());
        relogio.put("dataFiscal", hoje.toString());
        v.put("agora", relogio);
        Optional<ConfigLocal> cfg = configuracao(c.pais().id(), hoje);
        v.put("configuracao", cfg.map(ConfigLocal::paraMapa).orElse(null));
        v.put("aliquotas", aliquotasVigentes(c.pais().id(), hoje));
        v.put("tiposDocumento", tiposDocumento(c.pais().id()));
        v.put("camposObrigatorios", camposObrigatorios(c.pais().id(), "todos", hoje));
        v.put("textos", textos(c.locale()));
        return v;
    }

    public List<Map<String, Object>> paisesComoMapa() {
        return paises().stream().map(p -> {
            Map<String, Object> m = p.paraMapa();
            m.put("temRegraFiscal", configuracao(p.id(), LocalDate.now(ZoneId.of(p.fusoIana()))).isPresent());
            return m;
        }).toList();
    }
}
