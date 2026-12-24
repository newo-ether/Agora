# Automação { #automation }

Agora fornece **Tarefas** salvos e escopo de conversação **Loop**. Abrir **Configurações → Automação** para controlar o acesso do modelo e a execução em segundo plano do Android.

## Tarefas { #tasks }

Abra **Tarefas** na navegação do aplicativo para criar e gerenciar prompts salvos. Uma tarefa contém um nome e um prompt, uma substituição opcional do modelo e uma programação manual, única, diária, semanal, mensal, mensal ou personalizada do cron.

Use **Executar agora** para executar uma tarefa sem aguardar sua programação. Cada execução cria um histórico com seu status e uma conversa gerada. Desabilitar a execução programada mantém a tarefa disponível para execuções manuais. Um cronograma único deve ser no futuro.

## Loops de conversa { #conversation-loops }

Um loop pertence a uma conversa e inicia outra geração após um intervalo configurado. Ele pode injetar um prompt em cada ciclo e possui um limite de segurança do ciclo máximo. Apenas um loop ativo pode pertencer a uma conversa.

## Ferramentas { #tools }

**Acessar tarefas e loops** está desabilitado por padrão. Quando ativado, o modelo pode criar, listar e excluir tarefas e pode iniciar ou interromper o loop da conversa atual. A permissão é verificada novamente quando uma ferramenta é executada; portanto, desligar a mesma bloqueia uma chamada proposta anteriormente para alterar o estado de automação.

!!! warning "Aviso"
    Ative o acesso à automação somente quando desejar que o modelo altere os horários persistentes. Um prompt agendado pode chamar provedores e ferramentas habilitadas em segundo plano.

## Execução em segundo plano { #background-execution }

A Agora normalmente usa alarmes inexatos adequados para baterias, então o Android pode atrasar uma corrida.

**Execução exata** Solicita alarmes exatos para tarefas e loops. No Android 12 e mais recente, a ativação do sistema **Alarmes e lembretes** Acesse o fluxo quando necessário. Se o acesso for negado ou posteriormente revogado, o Agora desativará a execução exata e voltará ao agendamento inexato.

**Otimização da bateria** Relata se o Android está otimizando o Agora. Toque na linha para abrir as configurações gerais de otimização de bateria do Android. O Agora atualiza o status quando a página é aberta ou retomada; Ele não solicita diretamente uma isenção para si.

Alarmes exatos e isenção de otimização de bateria podem melhorar a confiabilidade em segundo plano, mas não anulam a rede, o fornecedor de dispositivos ou outras restrições de fundo do Android.

## Confiança { #reliability }

Tarefas e loops usam o pipeline de geração de conversas normais e não criam um segundo gravador quando uma conversa está ocupada. A automação em execução exibe uma notificação contínua. Se uma conversa de destino já estiver gerando, a automação relata um resultado ocupado em vez de criar uma corrida concorrente.
