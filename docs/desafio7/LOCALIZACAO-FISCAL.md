# Desafio 7: localização e parametrização fiscal (Argentina, Uruguai, Paraguai)

Implementado sobre a branch do desafio 10 (`feature/desafio10-erp-completo`), seguindo a orientação
"O que deve ser feito" e a planilha `parametrizacao_fiscal_AR_UY_PY`. O script de exemplo da orientação
foi **adaptado ao banco real do ERP**: usa as tabelas `empresas` e `usuarios` que já existem, os nomes no
plural como o resto do projeto e nenhum bloco `$$` (o executor do Spring divide o `schema.sql` por `;`).

## 1. Os quatro passos da orientação

| Passo | Onde está |
|---|---|
| 1. Países de exemplo e regras fiscais | Argentina (ARCA/WSFE), Uruguai (DGI/CFE), Paraguai (DNIT/SIFEN), carregados da planilha no `schema.sql` (seção DESAFIO 7) |
| 2. O que varia, em tabela de parâmetros | `configuracoes_fiscais`, `aliquotas_imposto`, `tipos_documento_fiscal`, `campos_obrigatorios`, `moedas`, `paises`, `traducoes` |
| 3. Arquitetura: uma base de código lendo a configuração | `LocalizacaoService` (configuração por país e data, com cache) + `AdaptadorFiscal` (padrão Strategy) |
| 4. Exemplo simples no ERP | Tela **Administração → Localização fiscal**: troca de país, imposto, moeda, idioma e fuso mudando só por configuração |

## 2. Arquitetura

```
Tela / API ──► DocumentoFiscalService (núcleo, não conhece país)
                  │ 1. pede ao LocalizacaoService a configuração de (país, data fiscal)
                  │ 2. recebe alíquotas, moeda, casas decimais, fuso, idioma e o NOME do adaptador
                  │ 3. calcula itens e totais com esses valores
                  ▼
           RegistroAdaptadoresFiscais ──► ArgentinaWsfeAdapter | UruguayCfeAdapter | ParaguaySifenAdapter
                                          (assinar, transmitir, tratar rejeição; hoje SIMULADOS)
```

* **Valor** (alíquota, prazo, casas decimais, regex, formato de data) fica em tabela.
* **Lógica diferente** (falar com WSFE, CFE ou SIFEN) fica num adaptador, escolhido pela coluna `adaptador`.
* O núcleo não tem `if (pais == "PY")`. Também não havia nenhum `if` por país no código do desafio 10 para trocar (passo 5 da ordem sugerida).

## 3. Modelo de dados (como ficou no banco real)

| Grupo | Orientação | Banco do ERP | Chave |
|---|---|---|---|
| Catálogo global | `moeda`, `pais`, `traducao` | `moedas`, `paises`, `traducoes` | sem `empresa_id` |
| Configuração por país | `config_fiscal`, `aliquota_imposto`, `tipo_documento_fiscal`, `campo_obrigatorio` | `configuracoes_fiscais`, `aliquotas_imposto`, `tipos_documento_fiscal`, `campos_obrigatorios` | `pais_id` + vigência |
| Dados do negócio | `empresa`, `usuario`, `documento_fiscal`, `documento_item` | `empresas` (+`pais_id`, `fuso_iana`), `usuarios` (+`locale`), `documentos_fiscais`, `documento_fiscal_itens` | `empresa_id` |

* As empresas que já existem ficam com `pais_id = 'BR'`. O Brasil entra só no catálogo (moeda, idioma e fuso), **sem regra fiscal**, então nada muda para elas.
* O documento empresarial (`empresas.documento`) é o identificador fiscal do emissor (CUIT, RUT ou RUC).
* Permissões novas: `fiscal.view` e `fiscal.emit`. O proprietário recebe as duas; os perfis iniciais (Gerente, Vendedor, Financeiro) as recebem em empresas novas.
* Rotas registradas no `PermissaoInterceptor`: `GET /api/localizacao`, `/paises`, `/pendencias`, `/textos`; `PUT /api/localizacao/empresa` (company.update); `GET|POST /api/documentos-fiscais` e `POST /api/documentos-fiscais/{id}/cancelamento`.

## 4. Regras que fazem o modelo funcionar

* **Vigência sem sobreposição:** `[inicio, fim)` com `EXCLUDE USING gist` (extensão `btree_gist`). Quando a lei mudar, feche a linha antiga (`vigencia_fim`) e insira outra. Nunca edite linha antiga.
* **Cópia da regra no documento:** o item guarda `aliquota_percentual`; o documento guarda moeda, fuso, idioma, `sistema`, `versao_esquema` e `adaptador`. Uma nota emitida não muda se a configuração mudar.
* **Isolamento por empresa:** todo acesso filtra `empresa_id` (regra do desafio 10). Além disso, a FK composta `(documento_id, empresa_id)` impede um item de apontar para documento de outra empresa, e há Row-Level Security por `app.empresa_id`, que o serviço define em cada transação. **Atenção:** o RLS só tem efeito se a aplicação conectar com um papel que não seja dono das tabelas (no Neon, hoje, conecta como dono). Isso foi testado com um papel separado no PostgreSQL.
* **Tempo:** `emitido_em_utc` (o instante), `data_fiscal` (data local do emissor) e `fuso_iana`. 23h30 do dia 30/11 em Assunção é 02h30 de 1º/12 em UTC, mas pertence ao período fiscal do dia 30.
* **Rastreio do que falta:** `confirmado = false` marca o que veio da planilha e ainda precisa de validação oficial (as "células amarelas"). A tela lista essas pendências.
* **Arredondamento (premissa):** preço sem imposto; imposto calculado sobre a base já arredondada, nas casas decimais da moeda. Cada autoridade pode exigir outra regra.

## 5. Como demonstrar

1. Suba o ERP (`mvn spring-boot:run`) e entre como proprietário.
2. **Administração → Empresa**: preencha o *Documento* (ex.: `30-00000000-0` para a Argentina).
3. **Administração → Localização fiscal → Alterar país da empresa**: escolha Argentina.
4. **Emitir documento de exemplo**: Factura B, quantidade 3, preço 1000, alíquota IVA GERAL → base $ 3.000,00, IVA $ 630,00, total $ 3.630,00.
5. Troque para Paraguai e emita quantidade 2,5, preço 10001, IVA GERAL → Gs. 25.003 / 2.500 / 27.503 (o guarani não tem casas decimais).
6. Repare que os rótulos da tabela e do documento aparecem em espanhol ("Total general"), que a hora local e a data fiscal seguem o fuso do país e que o adaptador muda sozinho.
7. A mudança de regra por vigência está no item D de `exemplos-localizacao.sql` e no teste automatizado.

## 6. Como adicionar um país (ex.: Chile)

1. `INSERT` em `moedas` e `paises`.
2. `INSERT` em `configuracoes_fiscais`, `aliquotas_imposto`, `tipos_documento_fiscal` e `campos_obrigatorios`, com `confirmado = false` até a validação.
3. Se a autoridade usa outro protocolo, crie um `@Component` que implemente `AdaptadorFiscal` com o nome gravado na coluna `adaptador`.
4. Nenhuma outra classe muda.

## 7. Validação

* `mvn test -Dtest=LocalizacaoFiscalIntegrationTest` roda 12 testes num PostgreSQL descartável: AR 3630,00; PY 27503; fallback de idioma; fuso e data fiscal; nova vigência valendo só da data em diante; sobreposição recusada; campo obrigatório com vigência; regras de emissão; prazo de cancelamento de 48 h no Paraguai; isolamento entre empresas; rotas e permissões; migração repetível.
* Durante o desenvolvimento, o SQL foi executado num PostgreSQL 16 local, inclusive dividido por `;` como o Spring faz, e duas vezes seguidas. Os serviços Java foram executados contra esse banco e a tela foi testada no navegador.

## 8. Limitações e próximos passos

* **Valores a confirmar:** as vigências de 2000-01-01, o código `1` do Paraguai em `tipos_documento_fiscal` e todos os itens com `confirmado = false` precisam ser conferidos na ARCA, DGI e DNIT (Manual Técnico do SIFEN).
* **Adaptadores simulados:** geram CAE e CDC de mentira, sem certificado nem chamada real. O próximo passo é a integração real com WSFE, CFE e SIFEN.
* **Ligação com vendas e PDV:** hoje o documento fiscal é emitido pela tela de localização. Gerar o documento a partir de uma venda é o passo seguinte, e precisa ser alinhado com a equipe do desafio 9, porque também mexe no banco e nas telas.
* **Fuso fixo em outros módulos:** `InventarioService` e `IAService` ainda usam `America/Fortaleza` fixo. Podem passar a ler o fuso da empresa por `LocalizacaoService.daEmpresa(...)`.
* **Alteração de configuração global:** não há tela para isso, só SQL. Mudar uma alíquota vale para todas as empresas do país, então essa função deve ficar com um administrador da plataforma. Depois de alterar pelo banco, o cache expira em até 5 minutos (ou reinicie o servidor).
