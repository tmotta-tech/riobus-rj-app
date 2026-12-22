export async function lerTextoLimitado(resposta: Response, limiteBytes: number): Promise<string> {
  const tamanho = Number(resposta.headers.get("Content-Length") ?? 0);
  if (tamanho > limiteBytes) throw new Error("resposta externa excede o limite");
  if (!resposta.body) return "";
  const leitor = resposta.body.getReader();
  const pedacos: Uint8Array[] = [];
  let total = 0;
  while (true) {
    const { done, value } = await leitor.read();
    if (done) break;
    total += value.byteLength;
    if (total > limiteBytes) {
      await leitor.cancel("limite excedido");
      throw new Error("resposta externa excede o limite");
    }
    pedacos.push(value);
  }
  const unido = new Uint8Array(total);
  let posicao = 0;
  pedacos.forEach((pedaco) => { unido.set(pedaco, posicao); posicao += pedaco.byteLength; });
  return new TextDecoder().decode(unido);
}
