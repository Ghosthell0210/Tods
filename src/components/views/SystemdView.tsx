import {DeployConfig} from '../../types/deploy';
import {
  generateEnvFile,
  generateSystemdCommands,
  generateSystemdService,
} from '../../utils/generators';
import {resolveEnvFilePath, resolveServiceFilePath} from '../../utils/validation';
import {CodeViewer} from '../CodeViewer';

interface SystemdViewProps {
  config: DeployConfig;
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
}

export function SystemdView({config, onChange}: SystemdViewProps) {
  const serviceName = config.serviceName.trim() || 'rtcvpn';
  const serviceContent = generateSystemdService(config);
  const envContent = generateEnvFile(config);
  const commands = generateSystemdCommands(config);
  const servicePath = resolveServiceFilePath(config);
  const envPath = resolveEnvFilePath(config);

  return (
    <div className="space-y-8">
      <div className="space-y-2">
        <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
          Servicio systemd y registros journalctl
        </h1>
        <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
          Configura la unidad que mantendrá <code className="font-mono text-slate-800">{config.entryScript}</code>{' '}
          ejecutándose 24/7 en tu VPS con reinicio automático y consulta de logs en tiempo real.
        </p>
      </div>

      {/* Controls */}
      <div className="rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-5">
        <h2 className="text-base font-semibold text-slate-900">
          Opciones de la unidad
        </h2>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <label className="block space-y-1.5 sm:col-span-2">
            <span className="text-xs font-medium text-slate-700">Descripción del servicio</span>
            <input
              type="text"
              value={config.serviceDescription}
              onChange={(e) => onChange('serviceDescription', e.target.value)}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm text-slate-900"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Política de reinicio</span>
            <select
              value={config.restartPolicy}
              onChange={(e) =>
                onChange(
                  'restartPolicy',
                  e.target.value as DeployConfig['restartPolicy'],
                )
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            >
              <option value="always">always</option>
              <option value="on-failure">on-failure</option>
            </select>
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Espera antes de reiniciar (segundos)</span>
            <input
              type="number"
              min={1}
              max={300}
              value={config.restartSec}
              onChange={(e) =>
                onChange('restartSec', Math.max(1, Number(e.target.value) || 5))
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
            />
          </label>

          <div className="sm:col-span-2 flex flex-col justify-center space-y-2.5 pt-1">
            <label className="flex items-center gap-2.5 text-sm text-slate-800">
              <input
                type="checkbox"
                checked={config.enableUnbufferedPython}
                onChange={(e) => onChange('enableUnbufferedPython', e.target.checked)}
                className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
              />
              <span>
                Usar <code className="font-mono">-u</code> en Python para ver los logs al instante en <code className="font-mono">journalctl</code>
              </span>
            </label>

            <label className="flex items-center gap-2.5 text-sm text-slate-800">
              <input
                type="checkbox"
                checked={config.enableHardening}
                onChange={(e) => onChange('enableHardening', e.target.checked)}
                className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
              />
              <span>
                Incluir directivas de seguridad (<code className="font-mono">NoNewPrivileges</code>, <code className="font-mono">PrivateTmp</code>, <code className="font-mono">ProtectSystem=full</code>)
              </span>
            </label>

            <label className="flex items-center gap-2.5 text-sm text-slate-800">
              <input
                type="checkbox"
                checked={config.useEnvironmentFile}
                onChange={(e) => onChange('useEnvironmentFile', e.target.checked)}
                className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
              />
              <span>
                Cargar el número desde <code className="font-mono">{envPath}</code>
              </span>
            </label>
          </div>
        </div>
      </div>

      {/* Generated service files */}
      <CodeViewer
        title={`${serviceName}.service`}
        filename={`${serviceName}.service`}
        languageLabel="INI / systemd"
        description={`Copiar en ${servicePath}`}
        content={serviceContent}
      />

      {config.useEnvironmentFile ? (
        <CodeViewer
          title={`${serviceName}.env`}
          filename={`${serviceName}.env`}
          languageLabel="EnvironmentFile"
          description={`Guardar en ${envPath} con propietario root:${config.linuxUser} y permisos 640.`}
          content={envContent}
          compact
        />
      ) : null}

      {/* Commands grid */}
      <div className="space-y-4">
        <h2 className="text-lg font-semibold text-slate-900">
          Comandos de administración y logs
        </h2>

        <CodeViewer
          title="Instalar, habilitar e iniciar"
          languageLabel="bash"
          description="Ejecutar desde la carpeta donde guardaste los archivos generados."
          content={commands.installUnit}
          showLineNumbers={false}
          compact
        />

        <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
          <CodeViewer
            title="Seguir logs en tiempo real"
            languageLabel="journalctl"
            description="Muestra las líneas nuevas a medida que se conectan clientes."
            content={commands.logsLive}
            showLineNumbers={false}
            compact
          />
          <CodeViewer
            title="Filtrar eventos XMPP y llamadas"
            languageLabel="journalctl"
            description="Filtra [xmpp], CALL, OFFER y [open]."
            content={commands.logsFilterXmpp}
            showLineNumbers={false}
            compact
          />
          <CodeViewer
            title="Estado y últimos 100 eventos"
            languageLabel="systemctl"
            content={`${commands.status}\n${commands.logsRecent}`}
            showLineNumbers={false}
            compact
          />
          <CodeViewer
            title="Reiniciar, detener o deshabilitar"
            languageLabel="systemctl"
            content={`${commands.restart}\n${commands.stop}\n${commands.disable}`}
            showLineNumbers={false}
            compact
          />
        </div>

        {config.useEnvironmentFile ? (
          <CodeViewer
            title="Cambiar el número de servidor"
            languageLabel="bash"
            description="Edita el archivo de entorno y reinicia el servicio sin tocar la unidad."
            content={commands.editEnv}
            showLineNumbers={false}
            compact
          />
        ) : null}
      </div>
    </div>
  );
}
