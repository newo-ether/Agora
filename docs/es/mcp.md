# MCP { #model-context-protocol-mcp }

Agora puede conectarse a servidores MCP remotos y exponer sus herramientas a modelos de chat compatibles.

## Agregar un servidor { #add-a-server }

1. Abra **Ajustes → MCP**.
2. Toca **Añadir servidor MCP**.
3. Elija **Streamable HTTP** o **SSE**.
4. Introduzca un nombre para mostrar y una URL del servidor http:// o https://.
5. Agregue solo los encabezados HTTP personalizados requeridos por el servidor, luego guarde.

HTTP streatable es el transporte actual. SSE está disponible para servidores MCP heredados.

Los valores de encabezado personalizados utilizan el mismo almacenamiento de configuración de secretos que las claves API: normalmente, un sobre de AES-GCM de almacén de claves de Android, con un respaldo de texto sin formato de error de cifrado/encriptación. Pueden contener tokens de autorización, por lo que protege el dispositivo y las exportaciones y no agrega encabezados que el servidor no requiere.

## Conexión y descubrimiento de herramientas { #connection-and-tool-discovery }

Un servidor habilitado se conecta en segundo plano. Su estado se muestra como **Inactivo**, **Conectando**, **Conectado** o **Error de conexión**. Utilice **Reconectar** del menú del servidor o del editor para volver a intentar el descubrimiento.

Después de una conexión exitosa, Agora enumera las herramientas del servidor. Cada herramienta descubierta está habilitada de forma predeterminada; Abra el Editor del servidor para deshabilitar las herramientas individuales. Al desactivar el servidor, todas sus herramientas no están disponibles sin eliminar la configuración.

Los modelos reciben tres entradas fijas de MCP. `mcp_list_servers` Listas de servidores habilitados con ID estables, estado de conexión local y recuentos de herramientas disponibles, incluyendo servidores y servidores no disponibles sin herramientas. No se conecta ni se actualiza, y omite las URL de los puntos finales, los encabezados y los detalles de error. `mcp_search_tools` descubre las herramientas disponibles y devuelve sus esquemas de entrada completos; `mcp_call_tool` Invoca un `tool_id` descubierto exacto con un objeto `arguments`. El servidor valida los argumentos específicos de la herramienta.

La búsqueda es global por defecto; La cotización primero es opcional. Búsqueda admite palabras clave, búsqueda de consultas en vacío, filtrado y paginación exactos `server_id`. Devuelven los ID de servidor desconocidos o deshabilitados `invalid_server`; Servidores habilitados que no están conectados actualmente devuelven `server_unavailable`. Un servidor conectado válido sin herramientas coincidentes devuelve una página vacía. Una búsqueda en el ámbito nunca vuelve a caer en silencio a la búsqueda global. Solo se pueden descubrir o llamar las herramientas conectadas y habilitadas.

Las lecturas, búsquedas y llamadas de directorio utilizan la canalización de herramientas normal de Agora y sus resultados permanecen en el historial de conversaciones. Cambiar servidores o sus listas de herramientas no reescribe las tres definiciones de entrada o los resultados anteriores, preservando la elegibilidad de reutilización de caché de aviso. Agregar los cambios de entrada de la lista que prefijo una vez; Los aciertos reales aún dependen del proveedor, el modelo, el indicador del sistema, la ventana de contexto y la vida útil del caché.

## Editar o eliminar un servidor { #edit-or-remove-a-server }

Toque un servidor para editar su transporte, nombre, URL, encabezados personalizados, estado de conexión y herramientas habilitadas. Utilice el menú desbordamiento del servidor para volver a conectarlo o eliminarlo.

Eliminar un servidor elimina su configuración y hace que sus herramientas no estén disponibles. Se conserva el historial de conversación existente.

## Seguridad { #security }

Un servidor MCP puede causar efectos secundarios externos a través de sus herramientas. Solo conecte los servidores en los que confíe, revise su lista de herramientas y conceda las credenciales más limitadas posibles. Prefiere HTTPS fuera de una red local de confianza.

## Solución de problemas { #troubleshooting }

### Error de conexión { #connection-error }

- Confirme que la URL es accesible desde el dispositivo Android.
- Verifique que el transporte seleccionado coincida con el servidor.
- Verifique los encabezados de autenticación y los registros del servidor.
- Use **Reconectar** después de cambiar el servidor.

### No aparecen herramientas { #no-tools-appear }

- Confirme que el servidor está habilitado e informa **Conectado**.
- Vuelva a conectarse para actualizar el descubrimiento.
- Abra el editor y asegúrese de que las herramientas individuales estén habilitadas.

### No se ofrece una herramienta al modelo { #a-tool-is-not-offered-to-the-model }

El modelo/proveedor activo debe admitir la llamada a la herramienta. También verifique que el servidor y la herramienta específica estén habilitadas.
