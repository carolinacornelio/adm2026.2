-- =====================================================================
-- Desafio 7 - consultas de demonstração (rodar no DBeaver, depois de subir
-- o ERP pelo menos uma vez, para o schema.sql criar as tabelas).
-- Somente leitura, exceto o item D, que termina em ROLLBACK.
-- =====================================================================

-- A) REGRA DE IMPOSTO E MOEDA: documentos emitidos pela tela "Localização fiscal".
--    Esperado no exemplo do guia: AR 3 x 1000,00 -> base 3000,00 / IVA 630,00 / total 3630,00
--                                 PY 2,5 x 10001 -> base 25003 / IVA 2500 / total 27503
SELECT d.id, d.pais_id, d.tipo_documento, d.moeda, m.casas_decimais,
       i.descricao, i.aliquota_codigo, i.aliquota_percentual, i.base, i.valor_imposto, d.total, d.status
  FROM documentos_fiscais d
  JOIN documento_fiscal_itens i ON i.empresa_id = d.empresa_id AND i.documento_id = d.id
  JOIN moedas m ON m.codigo = d.moeda
 ORDER BY d.id DESC
 LIMIT 20;

-- B) IDIOMA: o mesmo texto pela chave e pelo locale do país (fallback es-PY -> es -> pt-BR).
SELECT p.id, p.locale_padrao,
       COALESCE((SELECT texto FROM traducoes WHERE chave = 'ui.total_geral' AND locale = p.locale_padrao),
                (SELECT texto FROM traducoes WHERE chave = 'ui.total_geral' AND locale = split_part(p.locale_padrao, '-', 1)),
                (SELECT texto FROM traducoes WHERE chave = 'ui.total_geral' AND locale = 'pt-BR')) AS total_geral
  FROM paises p
 ORDER BY p.id;

-- C) FUSO: o instante fica em UTC; a hora local é calculada só na consulta.
SELECT d.id, d.pais_id, d.emitido_em_utc,
       d.emitido_em_utc AT TIME ZONE d.fuso_iana AS hora_local,
       d.data_fiscal
  FROM documentos_fiscais d
 ORDER BY d.id DESC
 LIMIT 20;

-- D) MUDAR UMA REGRA SEM MEXER NO CÓDIGO (valor fictício, desfeito no ROLLBACK):
--    fecha a linha antiga e abre uma nova com vigência futura.
BEGIN;
UPDATE aliquotas_imposto SET vigencia_fim = DATE '2027-01-01'
 WHERE pais_id = 'PY' AND imposto = 'IVA' AND codigo = 'GERAL' AND vigencia_fim IS NULL;
INSERT INTO aliquotas_imposto (pais_id, imposto, codigo, percentual, vigencia_inicio, confirmado)
VALUES ('PY', 'IVA', 'GERAL', 0.1100, DATE '2027-01-01', true);
SELECT x.data, a.percentual
  FROM (VALUES (DATE '2026-12-31'), (DATE '2027-01-01')) AS x(data)
  JOIN aliquotas_imposto a ON a.pais_id = 'PY' AND a.imposto = 'IVA' AND a.codigo = 'GERAL'
   AND a.vigencia_inicio <= x.data AND (a.vigencia_fim IS NULL OR x.data < a.vigencia_fim);
-- esperado: 2026-12-31 -> 0.1000 | 2027-01-01 -> 0.1100
ROLLBACK;

-- E) PENDÊNCIAS: tudo que veio da planilha e ainda precisa ser confirmado nas fontes oficiais.
SELECT 'configuracoes_fiscais' AS tabela, pais_id, sistema AS item FROM configuracoes_fiscais WHERE NOT confirmado
UNION ALL
SELECT 'aliquotas_imposto', pais_id, imposto || ' ' || codigo FROM aliquotas_imposto WHERE NOT confirmado
UNION ALL
SELECT 'tipos_documento_fiscal', pais_id, nome FROM tipos_documento_fiscal WHERE NOT confirmado
ORDER BY 1, 2, 3;
