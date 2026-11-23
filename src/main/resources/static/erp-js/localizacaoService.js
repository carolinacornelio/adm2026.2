/** Chamadas da tela de localização fiscal (desafio 7). */
import { apiService } from './apiService.js';
export const buscarLocalizacao = () => apiService.get('/localizacao');
export const listarPaises = () => apiService.get('/localizacao/paises');
export const listarPendencias = () => apiService.get('/localizacao/pendencias');
export const alterarPaisDaEmpresa = (dados) => apiService.put('/localizacao/empresa', dados);
export const listarDocumentosFiscais = () => apiService.get('/documentos-fiscais');
export const buscarDocumentoFiscal = (id) => apiService.get(`/documentos-fiscais/${encodeURIComponent(id)}`);
export const emitirDocumentoFiscal = (dados) => apiService.post('/documentos-fiscais', dados);
export const cancelarDocumentoFiscal = (id) => apiService.post(`/documentos-fiscais/${encodeURIComponent(id)}/cancelamento`, {});
