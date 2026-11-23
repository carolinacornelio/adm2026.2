package com.erp;

import org.springframework.stereotype.Component;

import java.util.*;

/** Mapeia o texto da coluna {@code adaptador} para o componente que fala com a autoridade fiscal. */
@Component
public class RegistroAdaptadoresFiscais {
    private final Map<String, AdaptadorFiscal> porNome = new HashMap<>();

    public RegistroAdaptadoresFiscais(List<AdaptadorFiscal> adaptadores) {
        for (AdaptadorFiscal a : adaptadores) {
            if (porNome.putIfAbsent(a.nome(), a) != null)
                throw new IllegalStateException("Dois adaptadores fiscais com o mesmo nome: " + a.nome());
        }
    }

    public AdaptadorFiscal obter(String nome) {
        AdaptadorFiscal a = porNome.get(nome);
        if (a == null) throw new IllegalStateException("Adaptador fiscal não registrado: " + nome
                + ". Crie um @Component que implemente AdaptadorFiscal com esse nome.");
        return a;
    }

    public Set<String> nomes() { return new TreeSet<>(porNome.keySet()); }
}
