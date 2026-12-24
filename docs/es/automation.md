# Automatización { #automation }

Agora proporciona **Tareas** guardado y **Bucle** con alcance de conversación. Abra **Ajustes → Automatización** para controlar el acceso al modelo y la ejecución en segundo plano de Android.

## Tareas { #tasks }

Abra **Tareas** desde la navegación de la aplicación para crear y administrar solicitudes guardadas. Una tarea contiene un nombre y un mensaje, una anulación de modelo opcional y un crono manual, único, diario, semanal, mensual, anual o personalizado de cinco campos.

Use **Ejecutar ahora** para ejecutar una tarea sin esperar su horario. Cada ejecución crea historial con su estado y conversación generada. Deshabilitar la ejecución programada mantiene la tarea disponible para ejecuciones manuales. Un horario único debe ser en el futuro.

## Bucles de conversación { #conversation-loops }

Un bucle pertenece a una conversación y comienza otra generación después de un intervalo configurado. Puede inyectar un aviso en cada ciclo y tiene un límite de seguridad de ciclo máximo. Solo un bucle activo puede pertenecer a una conversación.

## Herramientas { #tools }

**Acceder a tareas y bucles** está deshabilitado de forma predeterminada. Cuando está habilitado, el modelo puede crear, enumerar y eliminar tareas y puede iniciar o detener el bucle de la conversación actual. El permiso se comprueba de nuevo cuando se ejecuta una herramienta, por lo que desactivarlo bloquea una llamada propuesta previamente de cambiar el estado de automatización.

!!! warning "Aviso"
    Habilite el acceso de automatización solo cuando desee que el modelo cambie los horarios persistentes. Un mensaje programado puede llamar a proveedores y herramientas habilitadas en segundo plano.

## Ejecución del fondo { #background-execution }

Agora normalmente usa alarmas inexactas aptas para baterías, por lo que Android puede retrasar una ejecución.

**Ejecución exacta** Solicita alarmas exactas para tareas y bucles. En Android 12 y versiones posteriores, se abre el flujo de acceso del sistema **Alarmas y recordatorios** cuando sea necesario. Si se deniega el acceso o se revoca posteriormente, Agora desactiva la ejecución exacta y vuelve a la programación inexacta.

**Optimización de batería** informa si Android está optimizando actualmente Agora. Toque la fila para abrir la configuración general de optimización de la batería de Android. Agora actualiza el estado cuando la página se abre o se reanuda; No solicita directamente una exención por sí misma.

Las alarmas exactas y una exención de optimización de batería pueden mejorar la fiabilidad en segundo plano, pero no anula la red, el proveedor de dispositivos u otras restricciones en segundo plano de Android.

## Confiabilidad { #reliability }

Las tareas y los bucles usan la canalización de generación de conversación normal y no crean un segundo escritor cuando una conversación está ocupada. La automatización en ejecución muestra una notificación en curso. Si ya se está generando una conversación de destino, la automatización informa un resultado ocupado en lugar de crear una ejecución de competencia.
