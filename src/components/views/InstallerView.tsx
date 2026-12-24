import {DeployConfig} from '../../types/deploy';
import {
  generateInstallScript,
  generateUploadCommands,
} from '../../utils/generators';
import {CodeViewer} from '../CodeViewer';

interface InstallerViewProps {
  config: DeployConfig;
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
}

export function InstallerView({config, onChange}: InstallerViewProps) {
  const installScript = generateInstallScript(config);
  const uploadCmds = generateUploadCommands(config);

  return (
    <div className="space-y-8">
      <div className="space-y-2">
        <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
          Instalador todo en uno y subida al VPS
        </h1>
        <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
          Transfiere tu proyecto al VPS y ejecuta <code className="font-mono text-slate-800">install.sh</code>{' '}
          para verificar Python {config.pythonMinVersion}+, instalar dependencias, crear{' '}
          <code className="font-mono text-slate-800">.venv</code> y registrar la unidad{' '}
          <code className="font-mono text-slate-800">{config.serviceName}.service</code>.
        </p>
      </div>

      {/* Upload settings */}
      <div className="rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-base font-semibold text-slate-900">Método de transferencia</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              El script <code className="font-mono">install.sh</code> se adapta automáticamente al método elegido.
            </p>
          </div>

          <div className="inline-flex items-center gap-1 p-1 rounded-lg bg-slate-100" role="group" aria-label="Método de subida">
            <button
              type="button"
              onClick={() => onChange('uploadMethod', 'git')}
              className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                config.uploadMethod === 'git'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Clonar desde GitHub
            </button>
            <button
              type="button"
              onClick={() => onChange('uploadMethod', 'scp')}
              className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                config.uploadMethod === 'scp'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Subir por SCP
            </button>
          </div>
        </div>

        <div className="pt-4 border-t border-slate-200 flex flex-wrap items-center justify-between gap-3">
          <label className="flex items-start gap-3">
            <input
              type="checkbox"
              checked={config.interactiveInstaller}
              onChange={(e) => onChange('interactiveInstaller', e.target.checked)}
              className="mt-1 h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
            />
            <span className="text-sm text-slate-800">
              Modo interactivo en terminal (recomendado)
              <span className="block text-xs text-slate-500">
                Pregunta usuario, ruta y número con validación en vivo y ofrece ejecutar <code className="font-mono">check_network.sh</code> y abrir <code className="font-mono">journalctl</code> al terminar. También admite <code className="font-mono">bash install.sh -y</code>.
              </span>
            </span>
          </label>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">IP o dominio del VPS</span>
            <input
              type="text"
              value={config.sshHost}
              onChange={(e) => onChange('sshHost', e.target.value)}
              placeholder="IP_DE_TU_VPS"
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Puerto SSH</span>
            <input
              type="number"
              min={1}
              max={65535}
              value={config.sshPort}
              onChange={(e) =>
                onChange('sshPort', Math.max(1, Math.min(65535, Number(e.target.value) || 22)))
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Carpeta local del proyecto</span>
            <input
              type="text"
              value={config.localFolderName}
              onChange={(e) => onChange('localFolderName', e.target.value)}
              placeholder="Tofu-vpn"
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            />
          </label>
        </div>
      </div>

      {/* SSH and upload commands */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <CodeViewer
          title="1. Conectar por SSH"
          languageLabel="terminal"
          content={uploadCmds.sshConnect}
          showLineNumbers={false}
          compact
        />
        {config.uploadMethod === 'git' ? (
          <CodeViewer
            title="2. Clonar el repositorio (si prefieres hacerlo antes)"
            languageLabel="bash"
            content={uploadCmds.gitClone}
            showLineNumbers={false}
            compact
          />
        ) : (
          <CodeViewer
            title="2. Subir archivos desde tu PC"
            languageLabel="scp"
            description="Ejecuta este comando en otra terminal en tu computadora local."
            content={uploadCmds.scpUpload}
            showLineNumbers={false}
            compact
          />
        )}
      </div>

      {/* Full bash installer */}
      <CodeViewer
        title="install.sh"
        filename="install.sh"
        languageLabel="bash"
        description="Idempotente: comprueba Python, crea .venv, configura permisos, crea el servicio y evita arrancar con un marcador."
        content={installScript}
      />

      {/* Manual fallback */}
      <div className="space-y-4">
        <h2 className="text-lg font-semibold text-slate-900">
          Alternativa manual de prueba rápida
        </h2>
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
          <CodeViewer
            title="Crear entorno virtual manualmente"
            languageLabel="bash"
            content={uploadCmds.manualVenv}
            showLineNumbers={false}
            compact
          />
          <CodeViewer
            title="Prueba en primer plano"
            languageLabel="bash"
            description="Confirma que aparece [xmpp] conectado antes de activar systemd. Detén con Ctrl + C."
            content={uploadCmds.quickForegroundTest}
            showLineNumbers={false}
            compact
          />
        </div>
      </div>
    </div>
  );
}
