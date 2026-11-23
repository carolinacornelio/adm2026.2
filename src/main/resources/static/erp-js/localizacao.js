/**
 * Tela de localização fiscal (desafio 7). Tudo o que muda por país (moeda e casas decimais,
 * idioma dos rótulos, fuso, regra fiscal e adaptador) vem do servidor; esta tela não tem
 * nenhum "if (pais === ...)".
 */
import * as api from './localizacaoService.js';
import { carregarPermissoes, pode } from './permissoesService.js';
import { esc, data, mensagem, carregando, selo, abrirFormulario, confirmar } from './adminUi.js';

const msg = document.getElementById('msg'), conteudo = document.getElementById('conteudo'), acoes = document.getElementById('acoesPagina');

/** Valor na moeda do documento, com as casas decimais da tabela moedas (o guarani não tem centavos). */
export function dinheiro(valor, moeda, casas, locale) {
    const n = Number(valor || 0);
    try {
        return new Intl.NumberFormat(locale || 'pt-BR', { style: 'currency', currency: moeda, minimumFractionDigits: casas, maximumFractionDigits: casas }).format(n);
    } catch {
        return `${moeda} ${n.toFixed(casas)}`;
    }
}

/** "2026-11-30T23:30" -> "30/11/2026 23:30", sem passar pelo fuso do navegador. */
export function dataHoraLocal(texto) {
    if (!texto) return '—';
    const [d, h = ''] = String(texto).split('T');
    return `${data(d)} ${h.slice(0, 5)}`.trim();
}

export const percentual = (fracao) => `${(Number(fracao || 0) * 100).toLocaleString('pt-BR', { maximumFractionDigits: 2 })}%`;
const t = (textos, chave) => esc((textos && textos[chave]) || chave);
const seloSituacao = (s) => selo(s, { AUTORIZADO: 'ok', CANCELADO: 'neutro', REJEITADO: 'erro', PENDENTE: 'alerta' }[s] || 'neutro');
const seloConfirmacao = (ok) => (ok ? selo('Confirmado', 'ok') : selo('A confirmar', 'alerta'));

function blocoRegra(v) {
    const c = v.configuracao;
    if (!c) {
        return `<section class="loc-secao"><h2>Regra fiscal vigente</h2>
            <p>${esc(v.pais.nome)} ainda não tem regra fiscal configurada. Para testar a emissão, altere o país da empresa para Argentina, Uruguai ou Paraguai.</p></section>`;
    }
    const horas = (h) => (h == null ? '—' : `${esc(h)} h`);
    return `<section class="loc-secao"><h2>Regra fiscal vigente ${seloConfirmacao(c.confirmado)}</h2>
        <div class="detalhe-lista">
            <div><small>Sistema / autoridade</small><strong>${esc(c.sistema)} · ${esc(c.autoridade)}</strong></div>
            <div><small>Modelo de autorização</small><strong>${esc(c.modeloAutorizacao)}</strong></div>
            <div><small>Adaptador</small><strong>${esc(c.adaptador)}</strong></div>
            <div><small>Versão do esquema</small><strong>${esc(c.versaoEsquema || '—')}</strong></div>
            <div><small>Identificação do emissor</small><strong>${esc(c.tipoIdEmissor)}: ${esc(v.documentoEmpresa || 'não informado')}</strong></div>
            <div><small>Prazo de transmissão</small><strong>${horas(c.prazoTransmissaoHoras)}</strong></div>
            <div><small>Prazo de cancelamento</small><strong>${horas(c.prazoCancelamentoHoras)}</strong></div>
            <div><small>Formato de data no XML</small><strong>${esc(c.formatoDataXml)}</strong></div>
            <div><small>Vigência</small><strong>desde ${data(c.vigenciaInicio)}${c.vigenciaFim ? ` até ${data(c.vigenciaFim)}` : ''}</strong></div>
        </div></section>`;
}

function blocoTabelas(v) {
    if (!v.configuracao) return '';
    const aliquotas = v.aliquotas.map((a) => `<tr><td>${esc(a.imposto)}</td><td>${esc(a.codigo)}</td><td>${percentual(a.percentual)}</td><td>${data(a.vigenciaInicio)}</td><td>${seloConfirmacao(a.confirmado)}</td></tr>`).join('');
    const tipos = v.tiposDocumento.map((d) => `<tr><td>${esc(d.codigo)}</td><td>${esc(d.nome)}</td><td>${d.discriminaImposto == null ? 'a confirmar' : d.discriminaImposto ? 'sim' : 'não'}</td><td>${esc(d.exigeReceptorIdentificado || 'a confirmar')}</td></tr>`).join('');
    return `<section class="loc-secao"><h2>Alíquotas vigentes hoje</h2>
        <div class="tabela-rolavel"><table class="tabela"><thead><tr><th>Imposto</th><th>Código</th><th>Alíquota</th><th>Desde</th><th>Fonte</th></tr></thead><tbody>${aliquotas}</tbody></table></div></section>
        <section class="loc-secao"><h2>Tipos de documento</h2>
        <div class="tabela-rolavel"><table class="tabela"><thead><tr><th>Código</th><th>Documento</th><th>Discrimina imposto</th><th>Receptor identificado</th></tr></thead><tbody>${tipos}</tbody></table></div>
        <p>Campos obrigatórios hoje: ${v.camposObrigatorios.map(esc).join(', ') || '—'}.</p></section>`;
}

function blocoDocumentos(v, docs, info) {
    const tx = v.textos;
    const cabecalho = `<section class="loc-secao" id="secaoDocumentos"><h2>Documentos fiscais emitidos</h2>`;
    if (!docs.length) return `${cabecalho}<p>Nenhum documento emitido ainda.</p></section>`;
    const podeCancelar = pode(info, 'fiscal.emit');
    const linhas = docs.map((d) => `<tr>
        <td>${esc(d.numero || '—')}<br><small>${esc(d.tipoNome)} · ${esc(d.paisNome)}</small></td>
        <td>${data(d.dataFiscal)}<br><small>${dataHoraLocal(d.horaLocal).slice(11)} (${esc(d.fusoIana)})</small></td>
        <td class="loc-valor">${dinheiro(d.totalBase, d.moeda, d.casasDecimais, d.locale)}</td>
        <td class="loc-valor">${dinheiro(d.totalImposto, d.moeda, d.casasDecimais, d.locale)}</td>
        <td class="loc-valor"><strong>${dinheiro(d.total, d.moeda, d.casasDecimais, d.locale)}</strong></td>
        <td>${seloSituacao(d.status)}</td>
        <td><button type="button" class="botao secundario" data-ver="${esc(d.id)}">Ver</button>
            ${podeCancelar && d.status === 'AUTORIZADO' ? `<button type="button" class="botao secundario" data-cancelar="${esc(d.id)}">Cancelar</button>` : ''}</td></tr>`).join('');
    return `${cabecalho}<div class="tabela-rolavel"><table class="tabela"><thead><tr>
        <th>${t(tx, 'ui.numero')}</th><th>${t(tx, 'ui.data_fiscal')} / ${t(tx, 'ui.hora_local')}</th><th>${t(tx, 'ui.base')}</th><th>${t(tx, 'ui.imposto')}</th><th>${t(tx, 'ui.total_geral')}</th><th>${t(tx, 'ui.situacao')}</th><th>${t(tx, 'ui.acoes')}</th>
        </tr></thead><tbody>${linhas}</tbody></table></div></section>`;
}

async function blocoPendencias() {
    try {
        const p = await api.listarPendencias();
        if (!p.length) return '';
        return `<section class="loc-secao"><details><summary><strong>${esc(p.length)} parâmetro(s) da planilha ainda a confirmar na ARCA, DGI e DNIT</strong></summary>
            <div class="tabela-rolavel"><table class="tabela"><thead><tr><th>Tabela</th><th>País</th><th>Item</th></tr></thead><tbody>
            ${p.map((x) => `<tr><td>${esc(x.tabela)}</td><td>${esc(x.paisId)}</td><td>${esc(x.item)}</td></tr>`).join('')}</tbody></table></div></details></section>`;
    } catch { return ''; }
}

/** Mostra o documento com os rótulos no idioma DO DOCUMENTO (es-AR, es-PY...), não no do usuário. */
async function verDocumento(id) {
    try {
        const d = await api.buscarDocumentoFiscal(id), tx = d.textos;
        const f = (v) => dinheiro(v, d.moeda, d.casasDecimais, d.locale);
        const dlg = document.createElement('dialog');
        dlg.className = 'historico-dialog dialogo-form';
        dlg.innerHTML = `<div class="historico-topo"><h2>${t(tx, 'ui.documento')} ${esc(d.numero || '')}</h2></div>
            <div class="detalhe-lista">
                <div><small>${esc(d.paisNome)} · ${esc(d.sistema)}</small><strong>${esc(d.tipoNome)}</strong></div>
                <div><small>${t(tx, 'ui.emitido_em')}</small><strong>${dataHoraLocal(d.horaLocal)}</strong><br><small>${esc(d.emitidoEmUtc)} (UTC)</small></div>
                <div><small>${t(tx, 'ui.autorizacao')}</small><strong style="overflow-wrap:anywhere">${esc(d.codigoAutorizacao || '—')}</strong></div>
                <div><small>${t(tx, 'ui.situacao')}</small>${seloSituacao(d.status)}</div>
            </div>
            <div class="tabela-rolavel"><table class="tabela"><thead><tr><th>${t(tx, 'ui.descricao')}</th><th>${t(tx, 'ui.quantidade')}</th><th>${t(tx, 'ui.preco_unitario')}</th><th>${t(tx, 'ui.aliquota')}</th><th>${t(tx, 'ui.imposto')}</th></tr></thead><tbody>
            ${d.itens.map((i) => `<tr><td>${esc(i.descricao)}</td><td>${Number(i.quantidade).toLocaleString(d.locale)}</td><td class="loc-valor">${f(i.precoUnitario)}</td><td>${esc(i.aliquotaCodigo)} ${percentual(i.aliquotaPercentual)}</td><td class="loc-valor">${f(i.valorImposto)}</td></tr>`).join('')}
            </tbody></table></div>
            <div class="detalhe-lista">
                <div><small>${t(tx, 'ui.base')}</small><strong class="loc-valor">${f(d.totalBase)}</strong></div>
                <div><small>${t(tx, 'ui.imposto')}</small><strong class="loc-valor">${f(d.totalImposto)}</strong></div>
                <div><small>${t(tx, 'ui.total_geral')}</small><strong class="loc-valor">${f(d.total)}</strong></div>
            </div>
            <p class="loc-msg-autoridade">${esc(d.mensagemAutoridade || '')}</p>
            <p class="loc-msg-autoridade">Regra congelada na emissão: ${esc(d.adaptador)}${d.versaoEsquema ? `, esquema ${esc(d.versaoEsquema)}` : ''}, moeda ${esc(d.moeda)}, fuso ${esc(d.fusoIana)}.</p>
            <div class="botoes"><button type="button" class="botao primario" data-fechar>Fechar</button></div>`;
        document.body.appendChild(dlg);
        const fechar = () => { dlg.close(); dlg.remove(); };
        dlg.querySelector('[data-fechar]').addEventListener('click', fechar);
        dlg.addEventListener('cancel', (e) => { e.preventDefault(); fechar(); });
        dlg.showModal();
    } catch (e) { mensagem(msg, e.message); }
}

async function alterarPais(v) {
    const paises = await api.listarPaises();
    const ok = await abrirFormulario({
        titulo: 'Alterar país da empresa',
        campos: [
            { nome: 'paisId', rotulo: 'País fiscal', tipo: 'select', valor: v.pais.id, obrigatorio: true,
              opcoes: paises.map((p) => ({ valor: p.id, rotulo: `${p.nome} (${p.moeda}, ${p.locale})${p.temRegraFiscal ? '' : ' — sem regra fiscal'}` })) },
            { nome: 'fusoIana', rotulo: 'Fuso próprio (opcional)', valor: v.fusoProprio ? v.fusoIana : '',
              ajuda: 'Deixe vazio para usar o fuso do país. Use um nome IANA, como America/Asuncion.' },
        ],
        salvar: (valores) => api.alterarPaisDaEmpresa(valores),
    });
    if (ok) { mensagem(msg, 'País da empresa atualizado. Documentos já emitidos mantêm a regra da época.', 'sucesso'); renderizar(); }
}

async function emitirExemplo(v) {
    const c = v.configuracao;
    const ok = await abrirFormulario({
        titulo: `Emitir documento de exemplo (${v.pais.nome})`,
        textoSalvar: 'Emitir',
        campos: [
            { nome: 'tipoDocumento', rotulo: 'Tipo de documento', tipo: 'select', obrigatorio: true, valor: v.tiposDocumento[0]?.codigo,
              opcoes: v.tiposDocumento.map((d) => ({ valor: d.codigo, rotulo: `${d.codigo} · ${d.nome}` })) },
            { nome: 'descricao', rotulo: 'Descrição do item', valor: 'Produto de teste', obrigatorio: true },
            { nome: 'quantidade', rotulo: 'Quantidade', tipo: 'number', valor: '1', obrigatorio: true, passo: '0.0001' },
            { nome: 'precoUnitario', rotulo: `Preço unitário sem imposto (${c.moeda})`, tipo: 'number', valor: '', obrigatorio: true,
              passo: c.casasDecimais > 0 ? String(1 / 10 ** c.casasDecimais) : '1',
              ajuda: `${c.moeda} usa ${c.casasDecimais} casa(s) decimal(is); o cálculo arredonda nessa precisão.` },
            { nome: 'aliquotaCodigo', rotulo: 'Alíquota', tipo: 'select', obrigatorio: true, valor: '',
              opcoes: [{ valor: '', rotulo: 'Selecione a alíquota' },
                  ...v.aliquotas.map((a) => ({ valor: a.codigo, rotulo: `${a.imposto} ${a.codigo} (${percentual(a.percentual)})` }))] },
        ],
        salvar: (x) => api.emitirDocumentoFiscal({ tipoDocumento: x.tipoDocumento,
            itens: [{ descricao: x.descricao, quantidade: x.quantidade, precoUnitario: x.precoUnitario, aliquotaCodigo: x.aliquotaCodigo }] }),
    });
    if (ok) { mensagem(msg, 'Documento emitido pela configuração do país.', 'sucesso'); renderizar(); }
}

async function renderizar() {
    carregando(conteudo);
    try {
        const [v, info] = await Promise.all([api.buscarLocalizacao(), carregarPermissoes()]);
        const docs = await api.listarDocumentosFiscais();
        conteudo.innerHTML = `<div class="cartoes">
              <div class="cartao"><small>País fiscal</small><div class="indicador">${esc(v.pais.nome)}</div><small>Autoridade: ${esc(v.pais.autoridade)}</small></div>
              <div class="cartao"><small>Moeda</small><div class="indicador">${esc(v.pais.moeda)}</div><small>${esc(v.pais.casasDecimais)} casa(s) decimal(is) · ${dinheiro(1234.5, v.pais.moeda, v.pais.casasDecimais, v.pais.locale)}</small></div>
              <div class="cartao"><small>Idioma da interface</small><div class="indicador">${esc(v.locale)}</div><small>"${t(v.textos, 'ui.total_geral')}"</small></div>
              <div class="cartao"><small>Hora local (${esc(v.fusoIana)})</small><div class="indicador">${dataHoraLocal(v.agora.horaLocal).slice(11)}</div><small>Data fiscal: ${data(v.agora.dataFiscal)}</small></div>
            </div>
            ${blocoRegra(v)}${blocoTabelas(v)}${blocoDocumentos(v, docs, info)}${await blocoPendencias()}`;
        conteudo.querySelectorAll('[data-ver]').forEach((b) => b.addEventListener('click', () => verDocumento(b.dataset.ver)));
        conteudo.querySelectorAll('[data-cancelar]').forEach((b) => b.addEventListener('click', async () => {
            if (!(await confirmar('Cancelar este documento fiscal? O prazo de cancelamento do país é verificado pelo servidor.'))) return;
            b.disabled = true;
            try { await api.cancelarDocumentoFiscal(b.dataset.cancelar); mensagem(msg, 'Documento cancelado.', 'sucesso'); renderizar(); }
            catch (e) { mensagem(msg, e.message); b.disabled = false; }
        }));

        acoes.innerHTML = '';
        if (pode(info, 'fiscal.emit') && v.configuracao) {
            const b = document.createElement('button'); b.className = 'botao primario'; b.textContent = 'Emitir documento de exemplo';
            b.onclick = () => emitirExemplo(v);
            acoes.appendChild(b);
        }
        if (pode(info, 'company.update')) {
            const b = document.createElement('button'); b.className = 'botao secundario'; b.textContent = 'Alterar país da empresa';
            b.onclick = () => alterarPais(v).catch((e) => mensagem(msg, e.message));
            acoes.appendChild(b);
        }
    } catch (erro) { mensagem(msg, erro.message); conteudo.innerHTML = ''; }
}

if (typeof document !== 'undefined' && document.getElementById('conteudo')) renderizar();
