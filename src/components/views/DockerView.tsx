import {DeployConfig} from '../../types/deploy';
import {
  generateDockerCommands,
  generateDockerCompose,
  generateDockerfile,
  generateDockerIgnore,
} from '../../utils/generators';
import {CodeViewer} from '../CodeViewer';

interface DockerViewProps {
  config: DeployConfig;
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
}

export function DockerView({config, onChange}: DockerViewProps) {
  const dockerfile = generateDockerfile(config);
  const compose = generateDockerCompose(config);
  const dockerignore = generateDockerIgnore();
  const cmds = generateDockerCommands(config);

  return (
    <div className="space-y-8">
      <div className="space-y-2">
        <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
          Docker y Docker Compose
        </h1>
        <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
          Alternativa reproducible a <code className="font-mono text-slate-800">systemd</code> que
          empaqueta <code className="font-mono text-slate-800">{config.entryScript}</code> en una
          imagen Python ligera ejecutada por un usuario sin privilegios.
        </p>
      </div>

      <div className="rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-5">
        <h2 className="text-base font-semibold text-slate-900">
          Opciones del contenedor
        </h2>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Nombre de imagen</span>
            <input
              type="text"
              value={config.dockerImageName}
              onChange={(e) => onChange('dockerImageName', e.target.value)}
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Etiqueta (tag)</span>
            <input
              type="text"
              value={config.dockerImageTag}
              onChange={(e) => onChange('dockerImageTag', e.target.value)}
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Nombre del contenedor</span>
            <input
              type="text"
              value={config.dockerContainerName}
              onChange={(e) => onChange('dockerContainerName', e.target.value)}
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Imagen base Python</span>
            <select
              value={config.dockerPythonVersion}
              onChange={(e) =>
                onChange(
                  'dockerPythonVersion',
                  e.target.value as DeployConfig['dockerPythonVersion'],
                )
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            >
              <option value="3.11-slim">python:3.11-slim</option>
              <option value="3.12-slim">python:3.12-slim</option>
            </select>
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Política de reinicio</span>
            <select
              value={config.dockerRestartPolicy}
              onChange={(e) =>
                onChange(
                  'dockerRestartPolicy',
                  e.target.value as DeployConfig['dockerRestartPolicy'],
                )
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            >
              <option value="unless-stopped">unless-stopped</option>
              <option value="always">always</option>
              <option value="on-failure">on-failure</option>
            </select>
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Modo de red</span>
            <select
              value={config.dockerNetworkMode}
              onChange={(e) =>
                onChange(
                  'dockerNetworkMode',
                  e.target.value as DeployConfig['dockerNetworkMode'],
                )
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            >
              <option value="bridge">bridge (por defecto)</option>
              <option value="host">host (sin NAT extra)</option>
            </select>
          </label>
        </div>

        <p className="text-xs text-slate-600 leading-relaxed">
          {config.dockerNetworkMode === 'host'
            ? 'En modo host el contenedor usa directamente la pila de red del VPS, evitando NAT adicional para UDP/TURN.'
            : 'En modo bridge Docker aísla el contenedor y hace NAT para el tráfico saliente TCP/UDP. Si notas problemas con candidatos ICE/UDP, cambia a modo host.'}
        </p>
      </div>

      <div className="space-y-4">
        <CodeViewer
          title="docker-compose.yml"
          filename="docker-compose.yml"
          languageLabel="YAML"
          description="Lee RTCVPN_SERVER_NUMBER desde .env y rota logs automáticamente (máx. 3 archivos de 10 MB)."
          content={compose}
        />

        <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
          <CodeViewer
            title="Dockerfile"
            filename="Dockerfile"
            languageLabel="Docker"
            description="Usuario no-root (rtcvpn) y salida Python sin búfer."
            content={dockerfile}
          />
          <CodeViewer
            title=".dockerignore"
            filename=".dockerignore"
            languageLabel="text"
            description="Evita copiar .venv, .env ni archivos temporales en la imagen."
            content={dockerignore}
          />
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <CodeViewer
          title="1. Crear .env y levantar el contenedor"
          languageLabel="bash"
          description="El archivo .env se crea con permisos 600; reemplaza el marcador antes de arrancar."
          content={`${cmds.createEnv}\n${cmds.up}`}
          showLineNumbers={false}
          compact
        />
        <CodeViewer
          title="2. Ver logs, reiniciar o detener"
          languageLabel="bash"
          content={`${cmds.logs}\n${cmds.restart}\n${cmds.down}`}
          showLineNumbers={false}
          compact
        />
      </div>
    </div>
  );
}
