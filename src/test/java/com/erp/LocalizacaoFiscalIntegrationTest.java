package com.erp;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Desafio 7: o MESMO código se comporta conforme o país da empresa, só por configuração
 * (imposto e moeda, idioma, fuso, mudança de regra por vigência), com isolamento entre empresas.
 */
@SpringBootTest(properties = {"spring.config.import=optional:classpath:/sem-config-local.properties", "erp.ia.ollama.enabled=false"})
class LocalizacaoFiscalIntegrationTest {
    static final EmbeddedPostgres POSTGRES;
    static { try { POSTGRES = EmbeddedPostgres.start(); } catch (Exception e) { throw new ExceptionInInitializerError(e); } }
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "");
    }

    /** 23h30 do dia 30/11 em UTC-3 (Assunção e Buenos Aires) = 02h30 do dia 1º/12 em UTC. */
    static final Instant INSTANTE = Instant.parse("2026-12-01T02:30:00Z");

    @MockitoBean CurrentUser user;
    @MockitoBean OllamaClient ollama;
    @Autowired JdbcTemplate db;
    @Autowired AuthService auth;
    @Autowired Autorizacao aut;
    @Autowired LocalizacaoService loc;
    @Autowired DocumentoFiscalService fiscal;
    @Autowired PermissaoInterceptor interceptor;

    int empAr, empPy, donoAr;

    @BeforeEach void setup() {
        db.execute("TRUNCATE empresas CASCADE");
        loc.limparCache();
        Map<String, Object> a = cadastro("DEMO Argentina S.A.", "dono@ar.test"), p = cadastro("DEMO Paraguay S.A.", "dono@py.test");
        empAr = ((Number) ((Map<?, ?>) a.get("usuario")).get("empresaId")).intValue();
        donoAr = ((Number) ((Map<?, ?>) a.get("usuario")).get("id")).intValue();
        empPy = ((Number) ((Map<?, ?>) p.get("usuario")).get("empresaId")).intValue();
        int donoPy = ((Number) ((Map<?, ?>) p.get("usuario")).get("id")).intValue();
        db.update("UPDATE empresas SET pais_id = 'AR', documento = '30-00000000-0' WHERE id = ?", empAr);
        db.update("UPDATE empresas SET pais_id = 'PY', documento = '80000000-0' WHERE id = ?", empPy);
        when(user.usuario("AR")).thenReturn(donoAr); when(user.empresa("AR")).thenReturn(empAr);
        when(user.usuario("PY")).thenReturn(donoPy); when(user.empresa("PY")).thenReturn(empPy);
    }

    Map<String, Object> cadastro(String empresa, String email) {
        Map<String, Object> d = new HashMap<>(Map.of("nome", "Dono", "email", email, "senha", "segredo1", "empresa", empresa,
                "perguntaSeguranca1", "AMIGO_INFANCIA", "perguntaSeguranca2", "EMPREGO_SONHOS", "perguntaSeguranca3", "CIDADE_PAIS"));
        d.putAll(Map.of("respostaSeguranca1", "ana", "respostaSeguranca2", "medico", "respostaSeguranca3", "recife"));
        return auth.cadastrar(d);
    }

    static Map<String, Object> pedido(String tipo, Object quantidade, Object preco, String aliquota) {
        return Map.of("tipoDocumento", tipo, "itens", List.of(Map.of("descricao", "Produto de teste",
                "quantidade", quantidade, "precoUnitario", preco, "aliquotaCodigo", aliquota)));
    }

    static void igual(String esperado, Object obtido) { assertEquals(0, new BigDecimal(esperado).compareTo((BigDecimal) obtido), "esperado " + esperado + ", obtido " + obtido); }

    // ---------- A) regra de imposto e moeda ----------
    @Test void argentinaCalculaIva21EmPesos() {
        Map<String, Object> d = fiscal.emitirEm(empAr, donoAr, pedido("B", 3, "1000.00", "GERAL"), INSTANTE);
        igual("3000.00", d.get("totalBase")); igual("630.00", d.get("totalImposto")); igual("3630.00", d.get("total"));
        assertEquals("ARS", d.get("moeda"));
        assertEquals("ArgentinaWsfeAdapter", d.get("adaptador"));
        assertEquals("AUTORIZADO", d.get("status"));
        assertEquals(14, ((String) d.get("codigoAutorizacao")).length(), "CAE simulado de 14 dígitos");
    }

    @Test void paraguaiArredondaSemCasasDecimais() {
        Map<String, Object> d = fiscal.emitirEm(empPy, null, pedido("1", 2.5, 10001, "GERAL"), INSTANTE);
        igual("25003", d.get("totalBase")); igual("2500", d.get("totalImposto")); igual("27503", d.get("total"));
        assertEquals("PYG", d.get("moeda"));
        assertEquals(44, ((String) d.get("codigoAutorizacao")).length(), "CDC simulado de 44 dígitos");
    }

    // ---------- B) idioma ----------
    @Test void textoUsaIdiomaDoPaisComFallback() {
        assertEquals("Total general", loc.texto("ui.total_geral", "es-AR"));
        assertEquals("Total general", loc.texto("ui.total_geral", "es-PY"));
        assertEquals("Total general", loc.texto("ui.total_geral", "es-UY"));
        assertEquals("Total geral", loc.texto("ui.total_geral", "pt-BR"));
        assertEquals("Total geral", loc.texto("ui.total_geral", "fr-FR"));
        assertEquals("chave.inexistente", loc.texto("chave.inexistente", "es"));
        Map<String, Object> d = fiscal.emitirEm(empPy, null, pedido("1", 1, 1000, "GERAL"), INSTANTE);
        assertEquals("Total general", ((Map<?, ?>) d.get("textos")).get("ui.total_geral"));
    }

    // ---------- C) fuso ----------
    @Test void instanteEmUtcEDataFiscalLocal() {
        Map<String, Object> d = fiscal.emitirEm(empPy, null, pedido("1", 1, 1000, "GERAL"), INSTANTE);
        assertEquals("2026-12-01T02:30:00Z", d.get("emitidoEmUtc"));
        assertEquals("2026-11-30T23:30", d.get("horaLocal"));
        assertEquals("2026-11-30", String.valueOf(d.get("dataFiscal")));
    }

    // ---------- D) mudar uma regra sem mexer no código ----------
    @Test void novaVigenciaDeAliquotaValeSoDaDataEmDiante() {
        Map<String, Object> antigo = fiscal.emitirEm(empPy, null, pedido("1", 1, 10000, "GERAL"), INSTANTE);
        try {
            db.update("UPDATE aliquotas_imposto SET vigencia_fim = DATE '2027-01-01' WHERE pais_id='PY' AND imposto='IVA' AND codigo='GERAL' AND vigencia_fim IS NULL");
            db.update("INSERT INTO aliquotas_imposto (pais_id, imposto, codigo, percentual, vigencia_inicio, confirmado) VALUES ('PY','IVA','GERAL',0.1100,DATE '2027-01-01',true)");
            loc.limparCache();
            igual("0.1000", loc.aliquota("PY", "IVA", "GERAL", LocalDate.parse("2026-12-31")).orElseThrow());
            igual("0.1100", loc.aliquota("PY", "IVA", "GERAL", LocalDate.parse("2027-01-01")).orElseThrow());
            Map<String, Object> novo = fiscal.emitirEm(empPy, null, pedido("1", 1, 10000, "GERAL"), Instant.parse("2027-01-02T12:00:00Z"));
            igual("1100", novo.get("totalImposto"));
            // A nota antiga guardou a cópia da alíquota: não muda.
            Map<?, ?> item = (Map<?, ?>) ((List<?>) fiscal.buscar(empPy, ((Number) antigo.get("id")).intValue()).get("itens")).get(0);
            igual("0.1000", item.get("aliquotaPercentual"));
            // Dois períodos da mesma alíquota nunca se cruzam.
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> db.update(
                    "INSERT INTO aliquotas_imposto (pais_id, imposto, codigo, percentual, vigencia_inicio) VALUES ('PY','IVA','GERAL',0.12,DATE '2027-06-01')"));
        } finally {
            db.update("DELETE FROM aliquotas_imposto WHERE pais_id='PY' AND imposto='IVA' AND codigo='GERAL' AND vigencia_inicio = DATE '2027-01-01'");
            db.update("UPDATE aliquotas_imposto SET vigencia_fim = NULL WHERE pais_id='PY' AND imposto='IVA' AND codigo='GERAL' AND vigencia_inicio = DATE '2000-01-01'");
            loc.limparCache();
        }
    }

    @Test void campoObrigatorioRespeitaVigencia() {
        assertEquals(List.of("cae_e_vencimento"), loc.camposObrigatorios("AR", "B", LocalDate.parse("2026-11-30")));
        assertEquals(List.of("cae_e_vencimento", "condicao_iva_receptor"), loc.camposObrigatorios("AR", "B", LocalDate.parse("2026-12-01")));
    }

    // ---------- regras de emissão e cancelamento ----------
    @Test void recusaEmissaoSemConfiguracaoOuDadosValidos() {
        db.update("UPDATE empresas SET pais_id = 'BR' WHERE id = ?", empAr);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> fiscal.emitirEm(empAr, null, pedido("B", 1, 1, "GERAL"), INSTANTE));
        assertTrue(e.getMessage().contains("Não há configuração fiscal vigente para Brasil"), e.getMessage());
        db.update("UPDATE empresas SET pais_id = 'AR', documento = NULL WHERE id = ?", empAr);
        e = assertThrows(IllegalArgumentException.class, () -> fiscal.emitirEm(empAr, null, pedido("B", 1, 1, "GERAL"), INSTANTE));
        assertTrue(e.getMessage().contains("CUIT"), e.getMessage());
        db.update("UPDATE empresas SET documento = '30-00000000-0' WHERE id = ?", empAr);
        assertThrows(IllegalArgumentException.class, () -> fiscal.emitirEm(empAr, null, pedido("111", 1, 1, "GERAL"), INSTANTE));
        assertThrows(IllegalArgumentException.class, () -> fiscal.emitirEm(empAr, null, pedido("B", 1, 1, "BASICA"), INSTANTE));
        assertThrows(IllegalArgumentException.class, () -> fiscal.emitirEm(empAr, null, pedido("B", 0, 1, "GERAL"), INSTANTE));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM documentos_fiscais", Integer.class));
    }

    @Test void cancelamentoRespeitaPrazoDoPais() {
        int id = ((Number) fiscal.emitirEm(empPy, null, pedido("1", 1, 1000, "GERAL"), INSTANTE).get("id")).intValue();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> fiscal.cancelarEm(empPy, id, INSTANTE.plus(Duration.ofHours(49))));
        assertTrue(e.getMessage().contains("48 h"), e.getMessage());
        assertEquals("CANCELADO", fiscal.cancelarEm(empPy, id, INSTANTE.plus(Duration.ofHours(2))).get("status"));
        assertThrows(IllegalArgumentException.class, () -> fiscal.cancelarEm(empPy, id, INSTANTE.plus(Duration.ofHours(3))));
    }

    // ---------- isolamento entre empresas ----------
    @Test void empresaNaoVeNemCancelaDocumentoDeOutra() {
        int idAr = ((Number) fiscal.emitirEm(empAr, null, pedido("B", 1, 100, "GERAL"), INSTANTE).get("id")).intValue();
        assertTrue(fiscal.listar(empPy).isEmpty());
        assertThrows(NaoEncontradoException.class, () -> fiscal.buscar(empPy, idAr));
        assertThrows(NaoEncontradoException.class, () -> fiscal.cancelarEm(empPy, idAr, INSTANTE));
        // O próprio banco recusa um item apontando para documento de outra empresa.
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> db.update("""
                INSERT INTO documento_fiscal_itens (empresa_id, documento_id, item_seq, descricao, quantidade, preco_unitario,
                       aliquota_codigo, aliquota_percentual, base, valor_imposto) VALUES (?, ?, 9, 'x', 1, 1, 'GERAL', 0.1, 1, 0.1)
                """, empPy, idAr));
    }

    // ---------- país da empresa, rotas e migração ----------
    @Test void trocarPaisMudaConfiguracaoHoraLocalEIdioma() {
        db.update("UPDATE empresas SET pais_id = 'BR' WHERE id = ?", empAr);
        assertNull(loc.visaoDaEmpresa(empAr, donoAr, INSTANTE).get("configuracao"));
        loc.alterarPaisDaEmpresa(empAr, Map.of("paisId", "py"));
        Map<String, Object> v = loc.visaoDaEmpresa(empAr, donoAr, INSTANTE);
        assertEquals("ParaguaySifenAdapter", ((Map<?, ?>) v.get("configuracao")).get("adaptador"));
        assertEquals("2026-11-30T23:30", ((Map<?, ?>) v.get("agora")).get("horaLocal"));
        assertEquals("Total general", ((Map<?, ?>) v.get("textos")).get("ui.total_geral"));
        db.update("UPDATE usuarios SET locale = 'pt-BR' WHERE id = ?", donoAr);
        assertEquals("Total geral", ((Map<?, ?>) loc.visaoDaEmpresa(empAr, donoAr, INSTANTE).get("textos")).get("ui.total_geral"));
        assertThrows(IllegalArgumentException.class, () -> loc.alterarPaisDaEmpresa(empAr, Map.of("paisId", "AR", "fusoIana", "Marte/Olimpo")));
        assertThrows(IllegalArgumentException.class, () -> loc.alterarPaisDaEmpresa(empAr, Map.of("paisId", "CL")));
    }

    @Test void rotasExigemPermissoesFiscais() {
        assertEquals("fiscal.view", interceptor.exigida("GET", "/api/localizacao"));
        assertEquals("fiscal.view", interceptor.exigida("GET", "/api/documentos-fiscais/7"));
        assertEquals("fiscal.emit", interceptor.exigida("POST", "/api/documentos-fiscais"));
        assertEquals("fiscal.emit", interceptor.exigida("POST", "/api/documentos-fiscais/7/cancelamento"));
        assertEquals("company.update", interceptor.exigida("PUT", "/api/localizacao/empresa"));
        assertEquals(PermissaoInterceptor.AUTENTICADA, interceptor.exigida("GET", "/api/localizacao/textos"));
        assertTrue(aut.contexto("AR").pode("fiscal.emit"), "o proprietário recebe as permissões novas");
    }

    @Test void migracaoEhRepetivel() throws Exception {
        var script = new org.springframework.core.io.ClassPathResource("schema.sql");
        try (var cx = db.getDataSource().getConnection()) {
            for (int i = 0; i < 2; i++) org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(cx, script);
        }
        assertEquals(4, db.queryForObject("SELECT COUNT(*) FROM paises", Integer.class));
        assertEquals(7, db.queryForObject("SELECT COUNT(*) FROM aliquotas_imposto", Integer.class));
    }
}
