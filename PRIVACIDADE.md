# Política de Privacidade — RioBus RJ

**Última atualização:** 27 de agosto de 2026
**Aplicativo:** RioBus RJ (`br.com.riobusrj`)

O RioBus RJ mostra a posição dos ônibus municipais e do BRT do Rio de Janeiro.
Este documento descreve, sem eufemismo, o que sai do seu aparelho.

---

## O que o app não faz

- **Não pede cadastro nem login.** Não há conta, nome, e-mail ou telefone.
- **Não envia sua localização a servidor nenhum.** A permissão é opcional e serve
  apenas para centralizar o mapa no aparelho. O app funciona inteiro sem ela.
- **Não usa SDK de publicidade, analytics ou rastreamento.** Sem Firebase, sem
  Crashlytics, sem AppsFlyer, sem AdMob, sem Sentry.
- **Não gera identificador de usuário nem de instalação.** As requisições não
  carregam nada que distinga um aparelho de outro.
- **Não faz backup na nuvem.** `allowBackup` está desativado e as regras de
  extração excluem todo o conteúdo, inclusive em transferência entre aparelhos.
- **Não tem servidor próprio.** O app fala direto com as fontes públicas abaixo;
  não há intermediário que possa registrar seu uso.

## O que sai do aparelho

Requisições HTTPS aos feeds abertos da Prefeitura do Rio:

- `dados.mobilidade.rio/gps/sppo` — ônibus municipais
- `dados.mobilidade.rio/gps/brt` — BRT
- GTFS estático da SMTR, via data.rio — nomes, traçados, paradas e horários

Essas requisições pedem uma janela de tempo, não uma linha específica: o recorte
por linha acontece **no aparelho**, depois da resposta. Como em qualquer acesso à
internet, o provedor de cada serviço vê o endereço IP da conexão, conforme a
política dele.

## O que fica só no aparelho

Linhas favoritas, tema, intervalo de atualização, avisos de aproximação e o
catálogo GTFS baixado ficam no armazenamento privado do app.

Relatórios de fechamento inesperado são gravados **localmente** e só saem do
aparelho se você tocar em "Compartilhar" no aviso da abertura seguinte. Contêm a
pilha da exceção, a versão do app e o modelo do aparelho — nenhum dado pessoal.

## Segurança de rede

Todo o tráfego é HTTPS; tráfego não criptografado está bloqueado no
`networkSecurityConfig`. O app confia apenas nas autoridades certificadoras do
sistema, o que dificulta interceptação por proxy.

## Crianças

O app não coleta dados de identificação de ninguém e não direciona conteúdo a
crianças.

## Contato

Dúvidas e pedidos relativos à LGPD podem ser abertos como *issue* neste
repositório.

---

## Anexo — Declaração de Data Safety (Google Play)

| Pergunta | Resposta |
|---|---|
| O app coleta ou compartilha dados? | **Não** |
| Os dados são criptografados em trânsito? | **Sim** — só HTTPS |
| Há coleta de localização? | **Não** — usada só no aparelho, nunca enviada |

Nada a declarar em *Personal info*, *Financial info*, *Health*, *Messages*,
*Photos and videos*, *Contacts*, *Location*, *App activity* ou
*Device or other IDs*.
