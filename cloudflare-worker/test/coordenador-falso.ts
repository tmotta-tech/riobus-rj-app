import { ConsultasFonte, SnapshotsFonte } from "../src/fonte-snapshot";
import type { ConsultaUpstream, ResultadoUpstream } from "../src/upstream-coordinator";

/**
 * Stub do `UpstreamCoordinator` para testes que montam o `Env` na mao: `buscar`
 * e o mock da origem, e as consultas por fonte usam o MESMO codigo do Durable
 * Object (sem disco). Um objeto por nome, como no runtime.
 */
export function coordenadorFalso(buscar: (consulta: ConsultaUpstream) => Promise<ResultadoUpstream>) {
  const objetos = new Map<string, ReturnType<typeof criar>>();
  function criar() {
    const consultas = new ConsultasFonte(new SnapshotsFonte(buscar));
    return {
      buscar,
      consultarBrt: consultas.consultarBrt.bind(consultas)
    };
  }
  return {
    getByName(nome: string) {
      let objeto = objetos.get(nome);
      if (!objeto) objetos.set(nome, objeto = criar());
      return objeto;
    }
  };
}
