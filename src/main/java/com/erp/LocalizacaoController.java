package com.erp;

import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Localização da empresa (país, fuso, idioma) e configuração fiscal vigente. Ver docs/desafio7. */
@RestController
@RequestMapping("/api/localizacao")
public class LocalizacaoController {
    private final LocalizacaoService loc;
    private final Autorizacao aut;
    public LocalizacaoController(LocalizacaoService loc, Autorizacao aut) { this.loc = loc; this.aut = aut; }

    @GetMapping
    Map<String, Object> daEmpresa(@RequestHeader("Authorization") String a) {
        Autorizacao.Contexto c = aut.contexto(a);
        return loc.visaoDaEmpresa(c.empresaId(), c.usuarioId(), Instant.now());
    }

    @GetMapping("/paises")
    List<Map<String, Object>> paises() { return loc.paisesComoMapa(); }

    @GetMapping("/pendencias")
    List<Map<String, Object>> pendencias() { return loc.pendencias(); }

    /** Textos de interface no idioma pedido (ou no idioma efetivo do usuário). */
    @GetMapping("/textos")
    Map<String, String> textos(@RequestParam(required = false) String locale, @RequestHeader("Authorization") String a) {
        Autorizacao.Contexto c = aut.contexto(a);
        return loc.textos(locale == null || locale.isBlank() ? loc.daEmpresa(c.empresaId(), c.usuarioId()).locale() : locale);
    }

    @PutMapping("/empresa")
    Map<String, Object> alterarPais(@RequestBody Map<String, Object> dados, @RequestHeader("Authorization") String a) {
        Autorizacao.Contexto c = aut.contexto(a);
        loc.alterarPaisDaEmpresa(c.empresaId(), dados);
        return loc.visaoDaEmpresa(c.empresaId(), c.usuarioId(), Instant.now());
    }
}
