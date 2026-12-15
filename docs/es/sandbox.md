# Entorno aislado { #local-sandbox }

El entorno PRoot integrado ejecuta comandos de Linux en su dispositivo. Elija Alpine, Debian o Ubuntu; Cada distribución mantiene su propio sistema Linux y paquetes instalados.

## Disponibilidad { #availability }

La versión en F-Droid es compatible con el sandbox local. Las compilaciones de Google Play no proporcionan la ejecución local de sandbox.

## Elija e instale una distribución { #choose-and-install-a-distribution }

Abra **Ajustes → Terminal → Gestionar entorno aislado local**. Si el sistema seleccionado no está instalado, abra **Entorno → Distribución** y elija Alpine, Debian o Ubuntu. La selección se aplica inmediatamente y se recuerda en este dispositivo. Alpine es el valor predeterminado.

Elegir una distribución no la descarga. Toque la fila **Instalar** para descargar e instalar el sistema Linux seleccionado. Si falla la instalación, un mensaje temporal explica por qué; Use **Instalar** nuevamente para volver a intentarlo. Una vez que el sistema seleccionado está listo, las filas de configuración desaparecen y el panel muestra el sistema instalado. Para elegir una distribución diferente de un sistema instalado, primero restablezca el entorno actual; El restablecimiento elimina ese sistema y sus paquetes.

## Paquetes y archivos { #packages-and-files }

El panel muestra la distribución y la versión seleccionadas. Instale, elimine o actualice paquetes a través de los controles existentes. Sugerencias de instalación rápida Utilice los nombres de paquetes de esa distribución: Alpine usa `apk` y `build-base`, mientras que Debian y Ubuntu usan `apt` y `build-essential`. Los paquetes instalados permanecen con su distribución.

Todas las distribuciones comparten `/home/agora`, incluidos los archivos adjuntos y sus archivos de trabajo. La conmutación de distribuciones no copia ni elimina esos archivos. Los programas instalados dentro de una distribución, incluidos los entornos virtuales y los binarios compilados, pueden depender de esa distribución y es posible que deban instalarse nuevamente para otra.

El panel muestra el uso aproximado de archivos privados para el sistema Linux seleccionado y el directorio de inicio compartido, incluidos los archivos adjuntos. Se excluye el almacenamiento compartido. No hay una cuota de sandbox forzado de 2 GB; El espacio disponible depende del almacenamiento restante del dispositivo.

**Explorar archivos** Abre el espacio aislado en el Administrador de archivos del sistema. El acceso opcional **Almacenamiento compartido** expone los archivos compartidos del dispositivo en `/mnt/shared`; Los comandos Sandbox pueden leer y modificar ese contenido una vez que se otorga el acceso.

## Restablecer un entorno { #reset-an-environment }

**Restablecer entorno** Elimina solo el sistema Linux de la distribución seleccionada y sus paquetes instalados. Los archivos domésticos compartidos y otras distribuciones permanecen intactos. El sistema eliminado no se puede recuperar mediante deshacer; Use **Instalar** si desea un sistema nuevo para esa distribución.

## Límite de seguridad { #security-boundary }

PRoot Ejecuta una tierra de usuarios de Linux; No proporciona un kernel separado o una máquina virtual de hardware y no otorga Android root. Los comandos se ejecutan con el acceso otorgado a la aplicación. La política de VPN, DNS privado, portales cautivos o la política en segundo plano de Android pueden afectar las descargas y la red de espacios aislados.

Ver [Llamadas a herramientas](tools.md) y [Privacidad y seguridad](privacy.md).
