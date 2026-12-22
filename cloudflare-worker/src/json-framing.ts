function formatoEsperado(valor: unknown): boolean {
  if (valor !== null && typeof valor === "object" && !Array.isArray(valor)) return true;
  return Array.isArray(valor) && (valor.length === 0 || Array.isArray(valor[0]) ||
    (valor[0] !== null && typeof valor[0] === "object"));
}

export function extrairPrimeiroJson(texto: string): string {
  return resultadoJson(texto).json ?? "[]";
}

export type ResultadoJson = {
  encontrado: boolean;
  json: string | null;
};

export function resultadoJson(texto: string): ResultadoJson {
  let inicio = -1;
  const pilha: string[] = [];
  let emString = false;
  let escapado = false;

  for (let indice = 0; indice < texto.length; indice++) {
    const caractere = texto[indice];
    if (inicio === -1) {
      if (caractere === "[" || caractere === "{") {
        inicio = indice;
        pilha.push(caractere);
      }
      continue;
    }

    if (emString) {
      if (escapado) escapado = false;
      else if (caractere === "\\") escapado = true;
      else if (caractere === '"') emString = false;
      continue;
    }

    if (caractere === '"') {
      emString = true;
      continue;
    }
    if (caractere === "[" || caractere === "{") {
      pilha.push(caractere);
      continue;
    }
    if (caractere !== "]" && caractere !== "}") continue;

    const esperado = caractere === "]" ? "[" : "{";
    if (pilha.pop() !== esperado) {
      inicio = -1;
      emString = false;
      escapado = false;
      pilha.length = 0;
      continue;
    }
    if (pilha.length !== 0) continue;

    const candidato = texto.slice(inicio, indice + 1);
    inicio = -1;
    try {
      if (formatoEsperado(JSON.parse(candidato) as unknown)) return { encontrado: true, json: candidato };
    } catch { /* procura o proximo bloco nao sobreposto */ }
  }

  return { encontrado: false, json: null };
}

export function tipoJson(texto: string): "vazio-valido" | "valido" | "ausente" {
  const resultado = resultadoJson(texto);
  if (!resultado.encontrado) return "ausente";
  return resultado.json === "[]" ? "vazio-valido" : "valido";
}

export function sanearJson(raw: string): string {
  return extrairPrimeiroJson(raw);
}
