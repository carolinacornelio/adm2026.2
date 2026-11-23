package com.erp;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Documentos fiscais da empresa (emissão pelo país configurado). A empresa vem sempre do token. */
@RestController
@RequestMapping("/api/documentos-fiscais")
public class DocumentoFiscalController {
    private final DocumentoFiscalService service;
    private final Autorizacao aut;
    public DocumentoFiscalController(DocumentoFiscalService service, Autorizacao aut) { this.service = service; this.aut = aut; }

    @GetMapping
    List<Map<String, Object>> listar(@RequestHeader("Authorization") String a) { return service.listar(aut.contexto(a).empresaId()); }

    @GetMapping("/{id}")
    Map<String, Object> buscar(@PathVariable int id, @RequestHeader("Authorization") String a) { return service.buscar(aut.contexto(a).empresaId(), id); }

    @PostMapping
    Map<String, Object> emitir(@RequestBody Map<String, Object> dados, @RequestHeader("Authorization") String a) {
        return service.emitir(aut.contexto(a), dados);
    }

    @PostMapping("/{id}/cancelamento")
    Map<String, Object> cancelar(@PathVariable int id, @RequestHeader("Authorization") String a) {
        return service.cancelar(aut.contexto(a), id);
    }
}
