import {useState} from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  Circle,
  Download,
} from 'lucide-react';
import {DeployConfig, SectionId} from '../../types/deploy';
import {
  generateInstallScript,
  generateNetworkCheckScript,
  generateSystemdCommands,
  generateUploadCommands,
} from '../../utils/generators';
import {
  isPlaceholderNumber,
  isValidServerNumber,
  resolveEnvFilePath,
  resolveInstallDir,
  resolveServiceFilePath,
} from '../../utils/validation';
import {CodeViewer} from '../CodeViewer';

interface WizardViewProps {
  config: DeployConfig;
  completedSteps: string[];
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
  onToggleStep: (id: string) => void;
  onNavigate: (section: SectionId) => void;
  onDownloadZip: () => void;
}

type NetDiagnosticOutcome = 'none' | 'ok' | 'udp-fail' | 'tcp-fail';
type LogDiagnosticOutcome = 'none' | 'ok' | 'perm-error' | 'python-error' | 'not-started';

const WIZARD_STEPS = [
  {
    number: 1,
    title: 'Tu entorno',
    short: 'Entorno',
    checklistId: 'repo-clean',
  },
  {
    number: 2,
    title: 'Datos del VPS',
    short: 'Datos',
    checklistId: 'upload-vps',
  },
  {
    number: 3,
    title: 'Conectar y subir',
    short: 'Subir',
    checklistId: 'github-push',
  },
  {
    number: 4,
    title: 'Probar red TURN',
    short: 'Red TURN',
    checklistId: 'turn-network',
  },
  {
    number: 5,
    title: 'Instalar servicio',
    short: 'Instalar',
    checklistId: 'run-installer',
  },
  {
    number: 6,
    title: 'Verificar logs',
    short: 'Verificar',
    checklistId: 'systemd-verify',
  },
] as const;

export function WizardView({
  config,
  completedSteps,
  onChange,
  onToggleStep,
  onNavigate,
  onDownloadZip,
}: WizardViewProps) {
  const [step, setStep] = useState<number>(1);
  const [netOutcome, setNetOutcome] = useState<NetDiagnosticOutcome>('none');
  const [logOutcome, setLogOutcome] = useState<LogDiagnosticOutcome>('none');

  const installDir = resolveInstallDir(config);
  const envPath = resolveEnvFilePath(config);
  const servicePath = resolveServiceFilePath(config);
  const uploadCmds = generateUploadCommands(config);
  const systemdCmds = generateSystemdCommands(config);
  const installScript = generateInstallScript(config);
  const checkScript = generateNetworkCheckScript(config);

  const currentStepMeta = WIZARD_STEPS[step - 1];
  const isCurrentDone = completedSteps.includes(currentStepMeta.checklistId);

  const numberIsReal = isValidServerNumber(config.serverNumber);
  const numberIsPlaceholder = isPlaceholderNumber(config.serverNumber);

  const goToStep = (next: number) => {
    const clamped = Math.max(1, Math.min(WIZARD_STEPS.length, next));
    setStep(clamped);
    window.scrollTo({top: 0, behavior: 'auto'});
  };

  const handleMarkAndNext = () => {
    if (!isCurrentDone) {
      onToggleStep(currentStepMeta.checklistId);
    }
    if (step < WIZARD_STEPS.length) {
      goToStep(step + 1);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="space-y-1.5">
          <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
            Asistente interactivo para tu VPS
          </h1>
          <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
            Responde lo básico en cada paso y copia el comando exacto para tu servidor Ubuntu o Debian.
          </p>
        </div>
        <button
          type="button"
          onClick={onDownloadZip}
          className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium rounded-md border border-slate-300 bg-white text-slate-800 hover:bg-slate-50 transition-colors whitespace-nowrap shrink-0"
        >
          <Download className="w-3.5 h-3.5" aria-hidden="true" />
          <span>Descargar todo (.zip)</span>
        </button>
      </div>

      {/* Horizontal Stepper */}
      <div className="rounded-lg border border-slate-200 bg-white p-2 overflow-x-auto">
        <ol className="flex items-stretch gap-1 min-w-[600px]" aria-label="Pasos del asistente">
          {WIZARD_STEPS.map((item) => {
            const active = item.number === step;
            const done = completedSteps.includes(item.checklistId);
            return (
              <li key={item.number} className="flex-1 min-w-0">
                <button
                  type="button"
                  onClick={() => goToStep(item.number)}
                  className={`w-full flex items-center gap-2 px-3 py-2.5 rounded-md text-left transition-colors ${
                    active
                      ? 'bg-teal-50 text-teal-900'
                      : 'text-slate-600 hover:bg-slate-50 hover:text-slate-900'
                  }`}
                  aria-current={active ? 'step' : undefined}
                >
                  {done ? (
                    <CheckCircle2
                      className="w-4 h-4 text-teal-700 shrink-0"
                      aria-hidden="true"
                    />
                  ) : (
                    <Circle
                      className={`w-4 h-4 shrink-0 ${
                        active ? 'text-teal-700' : 'text-slate-300'
                      }`}
                      aria-hidden="true"
                    />
                  )}
                  <span className="min-w-0">
                    <span className="block text-[11px] font-mono text-slate-500 tabular-nums leading-none">
                      0{item.number}
                    </span>
                    <span className="block text-xs font-medium leading-tight mt-0.5 whitespace-nowrap truncate">
                      {item.short}
                    </span>
                  </span>
                </button>
              </li>
            );
          })}
        </ol>
      </div>

      {/* Step Content */}
      <div className="rounded-lg border border-slate-200 bg-white p-5 sm:p-7 space-y-6">
        <div className="flex flex-wrap items-baseline justify-between gap-2 pb-4 border-b border-slate-100">
          <h2 className="text-lg font-bold text-slate-900">
            {currentStepMeta.number}. {currentStepMeta.title}
          </h2>
          <span className="text-xs font-mono text-slate-500 tabular-nums">
            Paso {step} de {WIZARD_STEPS.length}
          </span>
        </div>

        {/* STEP 1: Choose situation */}
        {step === 1 ? (
          <div className="space-y-6">
            <div className="space-y-2.5">
              <p className="text-sm font-medium text-slate-800">
                ¿Qué sistema operativo tiene tu VPS?
              </p>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                {(['ubuntu', 'debian'] as const).map((os) => {
                  const selected = config.distro === os;
                  return (
                    <button
                      key={os}
                      type="button"
                      onClick={() => onChange('distro', os)}
                      className={`p-4 rounded-lg border text-left transition-colors ${
                        selected
                          ? 'border-teal-700 bg-teal-50/50 text-slate-900'
                          : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                      }`}
                    >
                      <span className="block text-sm font-semibold">
                        {os === 'ubuntu' ? 'Ubuntu (22.04 / 24.04)' : 'Debian (12 / 13)'}
                      </span>
                      <span className="block text-xs text-slate-500 mt-1">
                        Usa <code className="font-mono">apt-get</code> y <code className="font-mono">systemd</code> de serie.
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="space-y-2.5">
              <p className="text-sm font-medium text-slate-800">
                ¿Con qué usuario entras por SSH al VPS?
              </p>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <button
                  type="button"
                  onClick={() => onChange('linuxUser', 'root')}
                  className={`p-4 rounded-lg border text-left transition-colors ${
                    config.linuxUser === 'root'
                      ? 'border-teal-700 bg-teal-50/50 text-slate-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  <span className="block text-sm font-semibold font-mono">root</span>
                  <span className="block text-xs text-slate-500 mt-1">
                    La carpeta se ubicará en <code className="font-mono">/root/{config.githubRepo}</code>.
                  </span>
                </button>
                <button
                  type="button"
                  onClick={() =>
                    onChange(
                      'linuxUser',
                      config.distro === 'debian' ? 'debian' : 'ubuntu',
                    )
                  }
                  className={`p-4 rounded-lg border text-left transition-colors ${
                    config.linuxUser !== 'root'
                      ? 'border-teal-700 bg-teal-50/50 text-slate-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  <span className="block text-sm font-semibold">
                    Usuario normal ({config.distro === 'debian' ? 'debian' : 'ubuntu'})
                  </span>
                  <span className="block text-xs text-slate-500 mt-1">
                    La carpeta se ubicará en{' '}
                    <code className="font-mono">
                      /home/{config.distro === 'debian' ? 'debian' : 'ubuntu'}/{config.githubRepo}
                    </code>.
                  </span>
                </button>
              </div>
            </div>

            <div className="space-y-2.5">
              <p className="text-sm font-medium text-slate-800">
                ¿Cómo vas a subir tu código (<code className="font-mono text-slate-900">rtcvpn_server.py</code>, <code className="font-mono text-slate-900">xproto.py</code>, <code className="font-mono text-slate-900">requirements.txt</code>)?
              </p>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <button
                  type="button"
                  onClick={() => onChange('uploadMethod', 'git')}
                  className={`p-4 rounded-lg border text-left transition-colors ${
                    config.uploadMethod === 'git'
                      ? 'border-teal-700 bg-teal-50/50 text-slate-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  <span className="block text-sm font-semibold">Clonar desde GitHub</span>
                  <span className="block text-xs text-slate-500 mt-1">
                    Más cómodo para actualizar el código luego con <code className="font-mono">git pull</code>.
                  </span>
                </button>
                <button
                  type="button"
                  onClick={() => onChange('uploadMethod', 'scp')}
                  className={`p-4 rounded-lg border text-left transition-colors ${
                    config.uploadMethod === 'scp'
                      ? 'border-teal-700 bg-teal-50/50 text-slate-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  <span className="block text-sm font-semibold">Subir directo desde mi PC (SCP)</span>
                  <span className="block text-xs text-slate-500 mt-1">
                    Útil si todavía no publicas el repositorio en GitHub.
                  </span>
                </button>
              </div>
            </div>

            <div className="rounded-md border border-slate-200 bg-slate-50 p-4 text-xs text-slate-600 leading-relaxed">
              Si todavía no tienes VPS, recuerda elegir uno tradicional que permita tráfico{' '}
              <strong>saliente UDP en el puerto 3478</strong> (por ejemplo Oracle Cloud Free Tier, Hetzner o DigitalOcean).
              No necesitas abrir ningún puerto entrante.
            </div>
          </div>
        ) : null}

        {/* STEP 2: Minimal VPS details */}
        {step === 2 ? (
          <div className="space-y-6">
            <p className="text-sm text-slate-600">
              Completa estos campos y todos los comandos de los siguientes pasos quedarán listos para copiar y pegar.
            </p>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <label className="block space-y-1.5">
                <span className="text-xs font-medium text-slate-700">IP o dominio de tu VPS</span>
                <input
                  type="text"
                  value={config.sshHost}
                  onChange={(e) => onChange('sshHost', e.target.value)}
                  placeholder="203.0.113.10"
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
                <span className="text-xs font-medium text-slate-700">Usuario Linux</span>
                <input
                  type="text"
                  value={config.linuxUser}
                  onChange={(e) => onChange('linuxUser', e.target.value)}
                  spellCheck={false}
                  className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
                />
              </label>

              <label className="block space-y-1.5">
                <span className="text-xs font-medium text-slate-700">
                  Número de servidor (10 dígitos empezando por 53)
                </span>
                <input
                  type="text"
                  value={config.serverNumber}
                  onChange={(e) => onChange('serverNumber', e.target.value)}
                  placeholder="53XXXXXXXX"
                  spellCheck={false}
                  className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
                />
                {numberIsReal ? (
                  <span className="block text-[11px] text-teal-800">
                    Formato válido (10 dígitos empezando por 53).
                  </span>
                ) : numberIsPlaceholder ? (
                  <span className="block text-[11px] text-amber-800">
                    Marcador temporal: el instalador interactivo te pedirá el número real dentro del VPS.
                  </span>
                ) : (
                  <span className="block text-[11px] text-red-700">
                    Debe tener exactamente 10 dígitos y empezar con 53.
                  </span>
                )}
              </label>

              {config.uploadMethod === 'git' ? (
                <>
                  <label className="block space-y-1.5">
                    <span className="text-xs font-medium text-slate-700">Tu usuario de GitHub</span>
                    <input
                      type="text"
                      value={config.githubUser}
                      onChange={(e) => onChange('githubUser', e.target.value)}
                      placeholder="TU_USUARIO"
                      spellCheck={false}
                      className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
                    />
                  </label>
                  <label className="block space-y-1.5">
                    <span className="text-xs font-medium text-slate-700">Nombre del repositorio</span>
                    <input
                      type="text"
                      value={config.githubRepo}
                      onChange={(e) => onChange('githubRepo', e.target.value)}
                      placeholder="rtcvpn-server"
                      spellCheck={false}
                      className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
                    />
                  </label>
                </>
              ) : (
                <label className="block space-y-1.5 sm:col-span-2">
                  <span className="text-xs font-medium text-slate-700">
                    Nombre de tu carpeta local (donde están rtcvpn_server.py y requirements.txt)
                  </span>
                  <input
                    type="text"
                    value={config.localFolderName}
                    onChange={(e) => onChange('localFolderName', e.target.value)}
                    placeholder="Tofu-vpn"
                    spellCheck={false}
                    className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
                  />
                </label>
              )}
            </div>

            <div className="rounded-md border border-slate-200 bg-slate-50 px-4 py-3 text-xs text-slate-700 space-y-1">
              <div>
                <span className="text-slate-500">Carpeta en el VPS: </span>
                <code className="font-mono text-slate-900">{installDir}</code>
              </div>
              <div>
                <span className="text-slate-500">Servicio systemd: </span>
                <code className="font-mono text-slate-900">{servicePath}</code>
              </div>
            </div>
          </div>
        ) : null}

        {/* STEP 3: Connect & Upload */}
        {step === 3 ? (
          <div className="space-y-5">
            <p className="text-sm text-slate-600">
              Primero descarga los dos scripts listos (<code className="font-mono text-slate-800">install.sh</code> y{' '}
              <code className="font-mono text-slate-800">check_network.sh</code>) o el paquete{' '}
              <code className="font-mono text-slate-800">.zip</code> completo, y luego sube tu código al VPS.
            </p>

            <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
              <CodeViewer
                title="1. Entrar al VPS por SSH"
                languageLabel="terminal"
                content={uploadCmds.sshConnect}
                showLineNumbers={false}
                compact
              />
              {config.uploadMethod === 'git' ? (
                <CodeViewer
                  title="2. Clonar tu repositorio en el VPS"
                  languageLabel="bash"
                  content={uploadCmds.gitClone}
                  showLineNumbers={false}
                  compact
                />
              ) : (
                <CodeViewer
                  title="2. Subir tu carpeta desde tu PC"
                  languageLabel="scp"
                  description="Ejecuta esto en una terminal de tu PC, no dentro del VPS."
                  content={uploadCmds.scpUpload}
                  showLineNumbers={false}
                  compact
                />
              )}
            </div>

            <CodeViewer
              title="3. Subir install.sh y check_network.sh (desde tu PC)"
              languageLabel="scp"
              description="Si ya descargaste ambos archivos en tu carpeta de descargas:"
              content={`scp ${config.sshPort !== 22 ? `-P ${config.sshPort} ` : ''}install.sh check_network.sh ${config.linuxUser}@${config.sshHost}:${installDir}/`}
              showLineNumbers={false}
              compact
            />

            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                onClick={() => onNavigate('github')}
                className="text-xs font-medium text-teal-800 hover:underline"
              >
                ¿Aún no subes el código a GitHub? Ir a la sección GitHub →
              </button>
            </div>
          </div>
        ) : null}

        {/* STEP 4: Network diagnostic with interactive branch */}
        {step === 4 ? (
          <div className="space-y-5">
            <p className="text-sm text-slate-600">
              Antes de instalar nada, confirma desde dentro del VPS que tu proveedor deja salir tráfico hacia{' '}
              <code className="font-mono text-slate-800">auth.todus.cu:443</code>,{' '}
              <code className="font-mono text-slate-800">im.todus.cu:1756</code> y TURN{' '}
              <code className="font-mono text-slate-800">3478</code> (UDP/TCP).
            </p>

            <CodeViewer
              title="Ejecutar prueba de red"
              languageLabel="bash"
              content={`cd ${installDir} && bash check_network.sh`}
              showLineNumbers={false}
              compact
            />

            <div className="space-y-3">
              <p className="text-sm font-medium text-slate-800">
                ¿Qué resultado te mostró la terminal?
              </p>
              <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                <button
                  type="button"
                  onClick={() => setNetOutcome('ok')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    netOutcome === 'ok'
                      ? 'border-teal-700 bg-teal-50 text-teal-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  Todo salió [OK]
                </button>
                <button
                  type="button"
                  onClick={() => setNetOutcome('udp-fail')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    netOutcome === 'udp-fail'
                      ? 'border-amber-600 bg-amber-50 text-amber-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  Falló UDP 3478 (TURN)
                </button>
                <button
                  type="button"
                  onClick={() => setNetOutcome('tcp-fail')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    netOutcome === 'tcp-fail'
                      ? 'border-red-600 bg-red-50 text-red-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  Falló TCP 443 o 1756
                </button>
              </div>

              {netOutcome === 'ok' ? (
                <div className="rounded-md border border-teal-200 bg-teal-50/70 p-4 text-xs text-teal-900 flex items-start gap-2.5">
                  <CheckCircle2 className="w-4 h-4 text-teal-700 shrink-0 mt-0.5" aria-hidden="true" />
                  <span>
                    Tu VPS tiene conectividad completa (incluido STUN/UDP en el puerto 3478). Avanza al paso siguiente para ejecutar el instalador.
                  </span>
                </div>
              ) : null}

              {netOutcome === 'udp-fail' ? (
                <div className="rounded-md border border-amber-200 bg-amber-50/80 p-4 text-xs text-amber-950 space-y-2">
                  <div className="flex items-center gap-2 font-semibold">
                    <AlertTriangle className="w-4 h-4 text-amber-700 shrink-0" aria-hidden="true" />
                    <span>El puerto saliente UDP 3478 está bloqueado o no responde</span>
                  </div>
                  <p className="leading-relaxed">
                    Revisa en el panel de firewall de tu proveedor (por ejemplo, Security List / VCN en Oracle Cloud o Firewall en Hetzner) que el tráfico <strong>egress / saliente UDP</strong> esté permitido hacia <code className="font-mono">0.0.0.0/0</code> o al puerto <code className="font-mono">3478</code>. Si tu proveedor bloquea UDP por completo, necesitarás otro VPS.
                  </p>
                </div>
              ) : null}

              {netOutcome === 'tcp-fail' ? (
                <div className="rounded-md border border-red-200 bg-red-50/80 p-4 text-xs text-red-950 space-y-2">
                  <div className="flex items-center gap-2 font-semibold">
                    <AlertTriangle className="w-4 h-4 text-red-700 shrink-0" aria-hidden="true" />
                    <span>No hay salida TCP hacia toDus</span>
                  </div>
                  <p className="leading-relaxed">
                    Confirma que el VPS tiene DNS activo y salida libre por los puertos TCP <code className="font-mono">443</code> y <code className="font-mono">1756</code>. Puedes probar resolución DNS con <code className="font-mono">getent hosts im.todus.cu</code>.
                  </p>
                </div>
              ) : null}
            </div>

            <CodeViewer
              title="check_network.sh"
              filename="check_network.sh"
              languageLabel="bash + python3"
              content={checkScript}
              compact
            />
          </div>
        ) : null}

        {/* STEP 5: Run interactive installer */}
        {step === 5 ? (
          <div className="space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <p className="text-sm text-slate-600 max-w-xl">
                Ejecuta el instalador en tu VPS. En <strong>modo interactivo</strong> te pedirá cada dato con valores por defecto (solo pulsa Enter), validará el número y te ofrecerá ver los logs al finalizar.
              </p>
              <label className="inline-flex items-center gap-2 text-xs font-medium text-slate-800 whitespace-nowrap">
                <input
                  type="checkbox"
                  checked={config.interactiveInstaller}
                  onChange={(e) => onChange('interactiveInstaller', e.target.checked)}
                  className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
                />
                <span>Instalador interactivo en SSH</span>
              </label>
            </div>

            <CodeViewer
              title="Ejecutar el instalador en el VPS"
              languageLabel="bash"
              content={`cd ${installDir} && bash install.sh`}
              showLineNumbers={false}
              compact
            />

            <CodeViewer
              title="install.sh"
              filename="install.sh"
              languageLabel="bash"
              description={
                config.interactiveInstaller
                  ? 'Con preguntas en terminal y validación del número 53XXXXXXXX. También admite: bash install.sh -y'
                  : 'Modo automático sin preguntas.'
              }
              content={installScript}
            />
          </div>
        ) : null}

        {/* STEP 6: Verify logs & interactive troubleshooting */}
        {step === 6 ? (
          <div className="space-y-5">
            <p className="text-sm text-slate-600">
              Revisa los registros en vivo y confirma que aparezca la línea{' '}
              <code className="font-mono text-slate-800">
                [xmpp] conectado como {config.serverNumber}@im.todus.cu/..._Server
              </code>.
            </p>

            <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
              <CodeViewer
                title="Ver logs en vivo"
                languageLabel="journalctl"
                content={systemdCmds.logsLive}
                showLineNumbers={false}
                compact
              />
              <CodeViewer
                title="Filtrar conexión y llamadas"
                languageLabel="journalctl"
                content={systemdCmds.logsFilterXmpp}
                showLineNumbers={false}
                compact
              />
            </div>

            <div className="space-y-3">
              <p className="text-sm font-medium text-slate-800">
                ¿Qué ves en <code className="font-mono">journalctl</code>?
              </p>
              <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-2.5">
                <button
                  type="button"
                  onClick={() => setLogOutcome('ok')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    logOutcome === 'ok'
                      ? 'border-teal-700 bg-teal-50 text-teal-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  Veo [xmpp] conectado
                </button>
                <button
                  type="button"
                  onClick={() => setLogOutcome('not-started')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    logOutcome === 'not-started'
                      ? 'border-amber-600 bg-amber-50 text-amber-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  No arranca (falta número)
                </button>
                <button
                  type="button"
                  onClick={() => setLogOutcome('perm-error')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    logOutcome === 'perm-error'
                      ? 'border-red-600 bg-red-50 text-red-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  Permission denied
                </button>
                <button
                  type="button"
                  onClick={() => setLogOutcome('python-error')}
                  className={`px-3 py-2.5 rounded-md border text-xs font-medium text-left transition-colors ${
                    logOutcome === 'python-error'
                      ? 'border-red-600 bg-red-50 text-red-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  Error de Python o módulo
                </button>
              </div>

              {logOutcome === 'ok' ? (
                <div className="rounded-md border border-teal-200 bg-teal-50/70 p-4 text-xs text-teal-900 space-y-1">
                  <div className="flex items-center gap-2 font-semibold">
                    <CheckCircle2 className="w-4 h-4 text-teal-700 shrink-0" aria-hidden="true" />
                    <span>Servicio funcionando 24/7</span>
                  </div>
                  <p>
                    Ya puedes cerrar la terminal SSH: <code className="font-mono">systemd</code> lo mantendrá encendido y lo reiniciará automáticamente si se cae o si reinicias el VPS.
                  </p>
                </div>
              ) : null}

              {logOutcome === 'not-started' ? (
                <CodeViewer
                  title="Editar el número real y arrancar"
                  languageLabel="bash"
                  content={
                    config.useEnvironmentFile
                      ? `sudo nano ${envPath}\nsudo systemctl start ${config.serviceName}\nsudo journalctl -u ${config.serviceName} -f`
                      : `sudo nano ${servicePath}\nsudo systemctl daemon-reload && sudo systemctl start ${config.serviceName}\nsudo journalctl -u ${config.serviceName} -f`
                  }
                  showLineNumbers={false}
                  compact
                />
              ) : null}

              {logOutcome === 'perm-error' ? (
                <CodeViewer
                  title="Corregir propietario y permisos"
                  languageLabel="bash"
                  content={[
                    `sudo chown -R ${config.linuxUser}:${config.linuxUser} ${installDir}`,
                    ...(config.useEnvironmentFile
                      ? [`sudo chown root:${config.linuxUser} ${envPath} && sudo chmod 640 ${envPath}`]
                      : []),
                    `sudo systemctl restart ${config.serviceName}`,
                  ].join('\n')}
                  showLineNumbers={false}
                  compact
                />
              ) : null}

              {logOutcome === 'python-error' ? (
                <CodeViewer
                  title="Reinstalar dependencias en el entorno virtual"
                  languageLabel="bash"
                  content={[
                    `cd ${installDir}`,
                    'python3 --version',
                    `${installDir}/${config.venvDirName}/bin/pip install --upgrade pip`,
                    `${installDir}/${config.venvDirName}/bin/pip install -r requirements.txt`,
                    `sudo systemctl restart ${config.serviceName}`,
                  ].join('\n')}
                  showLineNumbers={false}
                  compact
                />
              ) : null}
            </div>
          </div>
        ) : null}

        {/* Wizard footer navigation */}
        <div className="pt-5 border-t border-slate-200 flex flex-wrap items-center justify-between gap-3">
          <button
            type="button"
            onClick={() => goToStep(step - 1)}
            disabled={step === 1}
            className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-medium rounded-md border border-slate-300 bg-white text-slate-700 hover:bg-slate-50 disabled:opacity-40 disabled:cursor-not-allowed transition-colors whitespace-nowrap"
          >
            <ArrowLeft className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Anterior</span>
          </button>

          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={() => onToggleStep(currentStepMeta.checklistId)}
              className="px-3 py-2 text-xs font-medium rounded-md border border-slate-200 text-slate-700 hover:bg-slate-50 transition-colors whitespace-nowrap"
            >
              {isCurrentDone ? 'Desmarcar paso' : 'Marcar como hecho'}
            </button>

            {step < WIZARD_STEPS.length ? (
              <button
                type="button"
                onClick={handleMarkAndNext}
                className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-medium rounded-md bg-teal-700 text-white hover:bg-teal-800 transition-colors whitespace-nowrap"
              >
                <span>Completar y seguir</span>
                <ArrowRight className="w-3.5 h-3.5" aria-hidden="true" />
              </button>
            ) : (
              <button
                type="button"
                onClick={handleMarkAndNext}
                className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-medium rounded-md bg-teal-700 text-white hover:bg-teal-800 transition-colors whitespace-nowrap"
              >
                <CheckCircle2 className="w-3.5 h-3.5" aria-hidden="true" />
                <span>{isCurrentDone ? 'Todo completado' : 'Finalizar despliegue'}</span>
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
