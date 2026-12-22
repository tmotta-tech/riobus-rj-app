# Histórico de versões

## 2.2.4 — 2026-12-21

- **aviso de programação vencida:** o guia da linha avisa quando as paradas e os horários da
  Prefeitura guardados no app passaram da validade. Os do arquivo atual valem até 31/12/2026. Os
  ônibus ao vivo não mudam.
- **intermunicipais sem "sinal atrasado" à toa:** a fonte do DETRO não informa o horário do GPS, e o app
  mostrava atraso mesmo com a consulta em dia. Agora o topo mostra "AO VIVO", e o detalhe do ônibus diz
  há quanto tempo foi a consulta e avisa que o horário do GPS não veio.

## 2.2.3 — 2026-12-12

- **ônibus se mexe desde o começo:** a projeção no traçado funciona já nos primeiros 90 s, usando uma
  parte da velocidade do GPS, e também com 4 ou mais linhas ou com os traçados escondidos.
- **ônibus parado fica parado:** abaixo de 3 km/h, ônibus e BRT não são adiantados no mapa.
- **catálogo do DETRO atualiza também em 4G/5G** (poucos KB). O GTFS (~25 MB) segue só no Wi-Fi.

## 2.2.2 — 2026-12-12

- **atualização não fica mais presa em 0%:** o download não exige mais bateria acima de 15%, e o app
  mostra "Aguardando Wi-Fi para baixar…" quando é esse o caso, com a opção de usar dados móveis.

## 2.2.1 — 2026-12-12

Correções da auditoria geral de 12/12 e o traçado por sentido.

- **ônibus anda na rua do próprio sentido:** ida e volta usam cada uma o seu traçado. O app baixa o
  GTFS de novo uma vez.
- **mapa completo depois de baixar o GTFS:** paradas e traçados recarregam sem reabrir o app.
- **aviso de chegada não repete** quando a fonte oscila por até 3 min.
- **com o servidor fora:** a espera entre consultas não aparece mais como erro, e acima de 6 linhas o
  app reveza entre elas.
- **escolher várias linhas seguidas** faz uma consulta só, com a seleção mais recente.
- **horários de feriados** que só existem no calendário de exceções passam a valer.

## 2.2.0 — 2026-11-12

Primeira versão depois da troca para as novas APIs da Prefeitura (ônibus e BRT pela base nova no
servidor desde 11–12/11). A partir daqui, o número do meio sobe a cada versão com novidade e o último
fica para correções.

- **ônibus deslizam no ritmo real:** o marcador leva entre uma posição e outra o tempo que o ônibus
  levou de fato (de 1,2 s até 30 s na Prefeitura e 2 min no DETRO), em vez de sempre 1,2 s. Acaba o
  "teletransporte" dos ônibus do DETRO, que recebem posições em lote a cada ~2 min.
- **mapa mais leve com muitos ônibus:** a região visível é lida uma vez por passo e dividida por todos
  os marcadores, e a animação para quando o app sai da tela.

## 2.1.11 — 2026-11-07

- **pronto para o fim das APIs antigas da Prefeitura:** quando o servidor do app fica fora, o app
  busca os ônibus e o BRT direto na API ITS da Prefeitura, e não mais na `/gps/sppo` e na `/gps/brt`,
  que deixam de existir até 30/11/2026. Até 6 linhas, no máximo a cada 30 s. As versões antigas
  continuam funcionando pelo servidor; só perdem esse recurso.

## 2.1.10 — 2026-10-22

- **ônibus mais perto de onde realmente está:** a posição da Prefeitura chega com ~37 s de atraso e o
  ônibus aparecia ~85 m atrás de onde estava de fato. Agora, nas linhas com traçado, ele parte adiantado
  pelo tempo que o sinal levou para chegar (até 1 min) e fica, em média, sobre o ônibus real. Na mesma
  chave de antes, em Configurações › Mapa.
- **seta dos ônibus DETRO volta a girar:** depois de sair do app e voltar, as gotas do DETRO ficavam
  apontando para o norte até o ônibus andar de novo (minutos, no ritmo da origem). Agora mantêm o rumo.

## 2.1.9 — 2026-10-21

- **correção de fechamento inesperado:** com "Continuar atualizando por 3 min ao sair" ou o aviso de
  aproximação ligados, sair do app e voltar logo em seguida podia fechá-lo. Agora o serviço de
  segundo plano é encerrado com segurança ao voltar.

## 2.1.8 — 2026-10-18

Ônibus andando no mapa entre uma atualização e outra.

- **ônibus seguem o traçado:** entre um sinal e outro o ônibus anda pela rua, na velocidade média dos
  últimos minutos, em vez de saltar em linha reta e ficar parado até o próximo sinal. A seta vira nas
  curvas. Vale para as linhas com traçado no mapa; ônibus parado, com sinal atrasado ou fora do
  traçado fica no GPS, como antes. Chave em Configurações › Mapa, ligada por padrão.
- **ajustes pelo servidor:** o app guarda a última configuração do servidor e a usa mesmo sem
  internet; uma função com problema pode ser desligada sem versão nova.
- **aviso de versão antiga:** quando uma versão deixar de funcionar com o servidor, o app avisa e
  leva às Configurações para atualizar.

## 2.1.7 — 2026-10-14

- **abre com os ônibus na tela:** ao sair do mapa o app guarda as últimas posições; se o Android
  tiver fechado o app, ele reabre mostrando esses ônibus (com a idade real do sinal) enquanto busca
  as posições novas, em vez de abrir com o mapa vazio.
- **"Continuar atualizando por 3 min ao sair"** (Configurações › Atualização ao vivo, desligado por
  padrão): depois de sair do app, segue buscando as linhas selecionadas a cada 30 s por até 3 min,
  com uma notificação enquanto isso. Ao voltar, o mapa já abre com as posições novas.
- com o aviso de aproximação ligado, as posições que ele já busca em segundo plano também passam a
  valer para o mapa ao abrir.

## 2.1.6 — 2026-10-14

Mapa mais estável e sem opção que não fazia diferença.

- **atualização a cada 15 s, sempre:** saiu a escolha de 15, 30 ou 60 s. O servidor busca posição
  nova a cada 15 s; consultar mais rápido repetia a resposta, e mais devagar só atrasava o mapa.
  Também em dados móveis (antes o app passava sozinho para 30 s).
- **"Economizar dados móveis"** em Configurações › Atualização ao vivo: nos dados móveis, busca a
  cada 30 s. Desligado por padrão.
- **menos falhas de servidor:** o servidor do app estourava o limite de processamento e parte das
  consultas falhava; agora ele lê só as linhas pedidas.

## 2.1.5 — 2026-10-14

Ônibus com GPS lento continuam no mapa.

- **esmaecer só depois de 30 min:** antes um ônibus esmaecia com 2 min sem notícia e sumia (com
  "ocultar inativos") com 3 min. Agora fica com aparência normal por até 30 min, esmaece depois
  disso e sai do mapa com 1 h. Quando o GPS da Prefeitura atrasa muito, nenhum ônibus em serviço
  some.
- ônibus com sinal atrasado aceitos até 30 min de atraso (antes 15).

## 2.1.4 — 2026-10-14

Ônibus que a Prefeitura publica com atraso voltam ao mapa.

- **sinal atrasado:** parte da frota municipal (em 14/10, o consórcio C e a faixa D13, ~1 em cada 4
  ônibus) chega com a posição de 7 a 9 min atrás e sumia do mapa. Agora aparece como ativo enquanto
  continuar transmitindo, e a ficha do ônibus diz "Sinal atrasado (N min)". Se parar de transmitir,
  esmaece e some (com "ocultar inativos") como qualquer outro.
- esses ônibus ficam fora da previsão de chegada, do cartão "Próximo no seu ponto" e do aviso de
  aproximação, que precisam de posição atual.

## 2.1.3 — 2026-10-13

Atualização do app que não deixa mais ninguém sem saber o que fazer.

- **aviso quando a atualização não instala:** antes o toque em "Instalar" podia não fazer nada; agora
  o app explica e oferece baixar a versão nova pelo navegador.
- **Samsung:** o aviso mostra onde desligar o Bloqueador automático, que barra a instalação nos
  Galaxy recentes (Configurações › Segurança e privacidade).
- **link fixo para baixar o app**, também em Configurações › Atualização do app.
- a tela de confirmação do Android abre de forma mais confiável, e a verificação do arquivo baixado
  deixou de reprovar à toa em aparelhos com Android 9.

## 2.1.2 — 2026-10-12

Previsão de chegada mais perto da realidade.

- **previsão desconta a idade do GPS:** a distância até o ponto era medida de onde o ônibus estava
  no último sinal (na SPPO, até ~2 min atrás); agora desconta o trecho andado desde então, no cartão
  "Próximo", no aviso de chegada e na folha do veículo.
- **precisão da previsão medida no próprio app:** a cada 2 min ele anota a previsão dos ônibus
  municipais e BRT e confere quando passam; o resultado fica em Configurações › Sobre › Precisão da
  previsão (dá para compartilhar ou zerar).

## 2.1.1 — 2026-10-12

Mapa mais fluido: o trabalho pesado de cada atualização saiu da thread da tela.

- **ônibus deslizam sem travar o mapa:** a animação não recompõe mais todos os marcadores a cada
  quadro; fora da tela, ou com mais de 150 ônibus, eles vão direto para a posição nova.
- **cartão "Próximo no seu ponto"** e avisos de chegada calculados em segundo plano, com os
  percursos de cada linha montados uma vez só.
- **busca de linhas** sem engasgo ao digitar; seletor e configurações não redesenham a cada
  atualização da frota.
- catálogo DETRO indexado e leituras do GTFS (traçados, paradas, "perto de você") em cache.
- **seta do BRT apontando certo:** a Prefeitura passou a mandar o rumo sem o ponto decimal (76,6°
  chegava como 766); o app corrige e confere com o deslocamento do ônibus.
- **linhas renumeradas:** quando a Prefeitura troca o número de uma linha antes de publicar o GTFS
  novo, o app acha traçado, paradas e horários pelo `route_id` da frota.
- **DETRO instável:** aviso automático enquanto a fonte oficial não responde; some sozinho.

## 2.1.0 — 2026-10-05

Previsão de chegada, cartão do próximo ônibus e aviso para linhas intermunicipais.

- **previsão de chegada até o seu ponto**, pela velocidade média real dos últimos minutos e em faixa
  de minutos ("4–6 min"); no DETRO, sem velocidade na fonte, usa 20 km/h até a média existir.
- **cartão "Próximo no seu ponto"** com um ônibus só, o que chega primeiro no sentido certo; chave em
  Configurações › Mapa. O pé do mapa mostra um cartão por vez.
- **aviso de chegada sem disparo falso:** exige o sentido e o percurso da linha, não só o raio.
- **DETRO:** marcar o lugar de embarque por toque longo no mapa ou "Avisar na minha posição"; placa de
  ponto na cor da linha, tocar remove; aviso ~8 min antes, também com o app fechado. Dica única do gesto.
- **trânsito no mapa** (Configurações › Mapa).
- tela "O que há de novo" uma vez depois de atualizar.

## 2.0.3 — 2026-09-24

Correção de ônibus "fantasmas" nas linhas municipais (SPPO) e no BRT.

- **SPPO mostrava a frota de 3 h antes como se fosse ao vivo.** A Prefeitura passou a gravar e filtrar
  o GPS em UTC; o Worker e o app consultavam e liam no relógio do Rio. Agora consultam em UTC, e um
  payload inteiro defasado vira falha visível ("dados defasados") em vez de mapa enganoso.
- **ônibus fora de viagem saem do mapa:** na SPPO, veículo sem sentido numa linha que informa sentido
  (80% estavam a mais de 300 m do traçado — garagem, pátio); no BRT, ignição desligada e parado.
- **idade do sinal:** SPPO com GPS de mais de 5 min e BRT com mais de 10 min (antes 1 h) não aparecem.
  A opacidade do marcador e o "ocultar inativos" passam a contar a idade do GPS, não só a da chegada.

## 2.0.2 — 2026-09-24

- volta o aviso de atualização sobre o mapa: quando uma versão nova termina de baixar em segundo plano
  (no Wi-Fi), ao abrir o app aparece "Versão X pronta para instalar" com "Instalar" e "Agora não".
  Ele tinha saído no redesenho da 2.0.0, que deixou a instalação só nas configurações.
- textos que ainda mandavam o usuário para "Opções" agora apontam para "Configurações".

## 2.0.1 — 2026-09-23

- o marcador em gota nunca mais vira círculo: parado ou com o dado atrasado, continua apontando o
  último rumo conhecido. O DETRO publica posição nova só a cada 2–3 min, e a regra "parado há mais
  de 2 min" transformava ônibus em movimento em círculos sem direção.
- o DETRO passa a ser consultado no máximo a cada 60 s (antes seguia o intervalo geral, de 15 s),
  porque repetia o mesmo dado. SPPO e BRT continuam no intervalo escolhido. O detalhe do veículo
  só marca "sinal atrasado" no DETRO depois de 90 s sem dado.
- Worker: cache das posições DETRO de 10 s para 30 s.

## 2.0.0 — 2026-09-23

Redesenho completo (rodadas 2 a 4 do handoff de design).

- **mapa:** cada ônibus vira uma gota com contorno e miolo brancos, apontando o rumo; encolhe no zoom
  afastado, vira círculo quando parado há mais de 2 min e ganha halo quando tocado. Saem a seta, o
  rastro e a etiqueta de código ao lado do ônibus (e a opção "Mostrar nomes das linhas").
- **cores das linhas:** paleta mais saturada, a mesma no mapa, nos chips e nos badges; o texto sobre
  cada cor é escolhido pelo contraste.
- **estilo do mapa:** rótulos cinza-azulados e vias expressas sem bege, no claro e no escuro.
- **cabeçalho:** uma superfície só, com estado, idade do dado ("atualizado há 8 s"), lembrete de
  ônibus parados ocultos e a faixa de chips com "Todas" e a contagem de cada linha. Sem conexão, só a
  linha de status fica âmbar.
- **filtro por linha:** as outras linhas ficam a 25% no mapa e aparece a faixa "só esta linha · N no ar"
  com "Ver todas".
- **barra inferior:** localização + "Escolher linhas" no primeiro uso; depois, localização + "Linhas N".
  Ocultar parados passa para as configurações e o botão de atualizar sai (o polling já cobre).
- **seletor de linhas em tela cheia:** busca com voz, filtros por sistema, quadro "No mapa" com medidor
  de 10 vagas, grupos Favoritas (as últimas usadas) e Perto de você (paradas a até 500 m), trecho
  buscado destacado e botão "Ver N linhas no mapa".
- **configurações em tela própria**, abertas pelo botão de ajustes do cabeçalho: tema escolhido por
  miniatura do mapa, "Abrir na minha localização" (desligado, o mapa reabre onde você parou),
  intervalo de atualização, avisos de aproximação, catálogo, nova versão com "Instalar" (em vez do
  aviso por cima do mapa), relatório de erro, fontes dos dados e licenças.
- **novo ícone:** arte com sol, morros, água e ônibus sobre fundo creme; no ícone temático do
  Android 13+, só morros e ônibus.

## 1.5.0 — 2026-09-22

- autoatualização por APK direto: verifica o Worker a cada ~12 h, baixa sozinho no Wi-Fi e mostra
  "Nova atualização disponível — toque aqui para instalar"; em Opções é possível verificar agora ou
  baixar e instalar pelos dados móveis. O APK é conferido por SHA-256 e pela mesma assinatura do
  app instalado. Desligada nas builds `debug` e `internal`.
- GTFS estático passa a vir só do Worker (`/gtfs/schedule`), nunca mais do item ArcGIS da Prefeitura
  (que passou a responder 403): a checagem agora é condicional (`If-None-Match`) e a cadência de
  verificação é separada da idade do conteúdo, então um feed aprovado há semanas não é rebaixado a
  cada abertura em Wi-Fi — só quando o Worker aprova algo realmente novo. A idade exibida em Opções
  passa a refletir a data de publicação do feed (`Last-Modified`), não a data em que o app baixou.

## 1.4.1 — 2026-09-21

- corrige a barra de status que se esticava pela tela inteira (e o mesmo risco nos botões compactos),
  introduzido quando as alturas fixas viraram altura mínima de toque.

## 1.4.0 — 2026-09-21

- avisos de chegada com o app fechado, por notificação, ativados em Opções (até 45 min);
- modo extra em Opções para desenhar os traçados de todas as linhas selecionadas;
- traçados DETRO no mapa, buscados em paralelo pelo Worker;
- guia de paradas não fica mais vazio para linhas que não operam no dia do download do GTFS;
- GTFS baixado de novo no Wi-Fi quando o calendário do feed expira;
- fila de avisos sem repetição e com teto; limite para Retry-After do Worker;
- teste de contrato de /veiculos entre app e Worker.

## 1.3.0 — 2026-08-29

- interrompe polling e sincronização GTFS enquanto o app está em segundo plano;
- reconcilia mudanças de conectividade sem expor estado intermediário vazio;
- rejeita observações datadas no futuro e impede regressão ou congelamento de marcadores;
- aproxima a janela de frescor SPPO do comportamento observado na origem pública;
- tenta novamente o Worker após falhas transitórias com recuo exponencial;
- expõe no painel de opções as licenças das fontes e a descoberta manual DETRO
  dos builds de desenvolvimento;
- faz o release falhar quando falta a chave do Maps;
- adiciona o módulo gerador de Baseline Profile, ainda pendente de geração em aparelho.

## 1.2.0 — 2026-08-23

- adiciona guia de linha com paradas, sentidos e faixas de horário do GTFS;
- inclui catálogo municipal offline e persistência atômica de paradas e frequências;
- preserva a ordem dos favoritos e migra instalações no formato antigo;
- adiciona avisos locais de aproximação enquanto o app está aberto;
- permite compartilhar e abrir diretamente linhas SPPO e BRT;
- consome configuração operacional versionada do Worker com defaults seguros.

## 1.1.0 — 2026-08-22

- consolida o redesign Compose e a política de direção específica por fonte;
- preserva direção nativa de SPPO/BRT e deriva rumo DETRO após movimento suficiente;
- estabiliza catálogo, marcadores, opções e validação Android em CI.
