import {AlertTriangle, CheckCircle2, ChevronRight} from 'lucide-react';
import {
  CHECKLIST_ITEMS,
  DeployConfig,
  SectionId,
  ValidationIssue,
} from '../../types/deploy';
import {
  resolveEnvFilePath,
  resolveInstallDir,
  resolveServiceFilePath,
  resolveVenvPath,
} from '../../utils/validation';

interface OverviewConfigViewProps {
  config: DeployConfig;
  issues: ValidationIssue[];
  completedSteps: string[];
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
  onToggleStep: (id: string) => void;
  onNavigate: (section: SectionId) => void;
}

export function OverviewConfigView({
  config,
  issues,
  completedSteps,
  onChange,
  onToggleStep,
  onNavigate,
}: OverviewConfigViewProps) {
  const installDir = resolveInstallDir(config);
  const venvPath = resolveVenvPath(config);
  const servicePath = resolveServiceFilePath(config);
  const envPath = resolveEnvFilePath(config);

  const errorCount = issues.filter((i) => i.severity === 'error').length;
  const warningCount = issues.filter((i) => i.severity === 'warning').length;

  return (
    <div className="space-y-8">
      <div className="space-y-2">
        <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
          Parámetros del despliegue
        </h1>
        <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
          Define una sola vez los datos de tu VPS y repositorio. Todos los archivos
          (<code className="font-mono text-slate-800">.service</code>,{' '}
          <code className="font-mono text-slate-800">install.sh</code>,{' '}
          <code className="font-mono text-slate-800">check_network.sh</code>, Docker y GitHub)
          se actualizan al instante.
        </p>
      </div>

      {/* Validation summary */}
      {issues.length > 0 ? (
        <div
          className={`rounded-lg border p-4 space-y-2 ${
            errorCount > 0
              ? 'border-red-200 bg-red-50/70'
              : 'border-amber-200 bg-amber-50/70'
          }`}
          role="status"
          aria-live="polite"
        >
          <div className="flex items-center gap-2 text-sm font-semibold text-slate-900">
            <AlertTriangle
              className={`w-4 h-4 shrink-0 ${
                errorCount > 0 ? 'text-red-700' : 'text-amber-700'
              }`}
              aria-hidden="true"
            />
            <span>
              {errorCount > 0
                ? `${errorCount} error(es) por corregir`
                : 'Configuración válida con avisos'}
              {errorCount > 0 && warningCount > 0 ? ` · ${warningCount} aviso(s)` : ''}
            </span>
          </div>
          <ul className="space-y-1.5 text-xs text-slate-700 pl-6 list-disc">
            {issues.map((issue) => (
              <li key={`${issue.field}-${issue.message}`}>
                <button
                  type="button"
                  onClick={() => onNavigate(issue.section)}
                  className="text-left hover:underline"
                >
                  <span className={issue.severity === 'error' ? 'font-medium text-red-800' : 'font-medium text-amber-900'}>
                    {issue.severity === 'error' ? 'Error: ' : 'Aviso: '}
                  </span>
                  {issue.message}
                </button>
              </li>
            ))}
          </ul>
        </div>
      ) : (
        <div className="rounded-lg border border-teal-200 bg-teal-50/60 px-4 py-3 flex items-center gap-2.5 text-sm text-teal-900">
          <CheckCircle2 className="w-4 h-4 text-teal-700 shrink-0" aria-hidden="true" />
          <span>Todos los parámetros tienen formato válido y están listos para exportar.</span>
        </div>
      )}

      {/* Main form + Resolved paths */}
      <div className="grid grid-cols-1 xl:grid-cols-12 gap-6 items-start">
        <div className="xl:col-span-7 rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-6">
          <div>
            <h2 className="text-base font-semibold text-slate-900">
              Identidad del VPS y servicio
            </h2>
            <p className="text-xs text-slate-500 mt-0.5">
              Los cambios se guardan automáticamente en este navegador.
            </p>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <label className="block space-y-1.5">
              <span className="text-xs font-medium text-slate-700">Sistema operativo</span>
              <select
                value={config.distro}
                onChange={(e) =>
                  onChange('distro', e.target.value as DeployConfig['distro'])
                }
                className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm text-slate-900"
              >
                <option value="ubuntu">Ubuntu (22.04 / 24.04)</option>
                <option value="debian">Debian (12 / 13)</option>
              </select>
            </label>

            <label className="block space-y-1.5">
              <span className="text-xs font-medium text-slate-700">Usuario Linux en el VPS</span>
              <input
                type="text"
                value={config.linuxUser}
                onChange={(e) => onChange('linuxUser', e.target.value)}
                placeholder="ubuntu"
                spellCheck={false}
                className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
              />
              <span className="block text-[11px] text-slate-500">
                Usa <code className="font-mono">root</code> si no tienes usuario dedicado; la ruta se ajusta sola.
              </span>
            </label>

            <label className="block space-y-1.5">
              <span className="text-xs font-medium text-slate-700">Nombre de unidad systemd</span>
              <input
                type="text"
                value={config.serviceName}
                onChange={(e) => onChange('serviceName', e.target.value)}
                placeholder="rtcvpn"
                spellCheck={false}
                className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
              />
            </label>

            <label className="block space-y-1.5">
              <span className="text-xs font-medium text-slate-700">
                Número de servidor (10 dígitos, inicia con 53)
              </span>
              <input
                type="text"
                value={config.serverNumber}
                onChange={(e) => onChange('serverNumber', e.target.value)}
                placeholder="53XXXXXXXX"
                spellCheck={false}
                className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
              />
              <span className="block text-[11px] text-slate-500">
                Por seguridad puedes dejar el marcador y reemplazarlo directamente en el VPS.
              </span>
            </label>

            <label className="block space-y-1.5">
              <span className="text-xs font-medium text-slate-700">Archivo principal Python</span>
              <input
                type="text"
                value={config.entryScript}
                onChange={(e) => onChange('entryScript', e.target.value)}
                placeholder="rtcvpn_server.py"
                spellCheck={false}
                className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
              />
            </label>

            <label className="block space-y-1.5">
              <span className="text-xs font-medium text-slate-700">Python mínimo requerido</span>
              <select
                value={config.pythonMinVersion}
                onChange={(e) =>
                  onChange(
                    'pythonMinVersion',
                    e.target.value as DeployConfig['pythonMinVersion'],
                  )
                }
                className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm text-slate-900 tabular-nums"
              >
                <option value="3.10">Python 3.10+</option>
                <option value="3.11">Python 3.11+</option>
              </select>
            </label>
          </div>

          <div className="pt-4 border-t border-slate-200 space-y-3">
            <label className="flex items-start gap-3">
              <input
                type="checkbox"
                checked={config.useCustomInstallDir}
                onChange={(e) => onChange('useCustomInstallDir', e.target.checked)}
                className="mt-1 h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
              />
              <span className="text-sm text-slate-800">
                Personalizar carpeta de instalación en el VPS
                <span className="block text-xs text-slate-500">
                  Si se desactiva, se usa <code className="font-mono">/home/&lt;usuario&gt;/&lt;repo&gt;</code> o <code className="font-mono">/root/&lt;repo&gt;</code>.
                </span>
              </span>
            </label>

            {config.useCustomInstallDir ? (
              <label className="block space-y-1.5 pl-7">
                <span className="text-xs font-medium text-slate-700">Ruta absoluta en el VPS</span>
                <input
                  type="text"
                  value={config.customInstallDir}
                  onChange={(e) => onChange('customInstallDir', e.target.value)}
                  placeholder="/opt/rtcvpn-server"
                  spellCheck={false}
                  className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
                />
              </label>
            ) : null}

            <label className="flex items-start gap-3">
              <input
                type="checkbox"
                checked={config.useEnvironmentFile}
                onChange={(e) => onChange('useEnvironmentFile', e.target.checked)}
                className="mt-1 h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
              />
              <span className="text-sm text-slate-800">
                Guardar el número en <code className="font-mono">EnvironmentFile</code> (recomendado)
                <span className="block text-xs text-slate-500">
                  Evita dejar el número escrito dentro de <code className="font-mono">{config.serviceName}.service</code> y facilita cambiarlo sin recargar la unidad.
                </span>
              </span>
            </label>
          </div>
        </div>

        <div className="xl:col-span-5 rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-5">
          <div>
            <h2 className="text-base font-semibold text-slate-900">Rutas resueltas</h2>
            <p className="text-xs text-slate-500 mt-0.5">
              Valores exactos que se escribirán en los scripts y el servicio.
            </p>
          </div>

          <dl className="divide-y divide-slate-100 text-xs">
            <div className="py-2.5 space-y-1">
              <dt className="text-slate-500">Carpeta del proyecto</dt>
              <dd className="font-mono text-slate-900 break-all">{installDir}</dd>
            </div>
            <div className="py-2.5 space-y-1">
              <dt className="text-slate-500">Intérprete del entorno virtual</dt>
              <dd className="font-mono text-slate-900 break-all">{venvPath}/bin/python</dd>
            </div>
            <div className="py-2.5 space-y-1">
              <dt className="text-slate-500">Archivo de servicio systemd</dt>
              <dd className="font-mono text-slate-900 break-all">{servicePath}</dd>
            </div>
            {config.useEnvironmentFile ? (
              <div className="py-2.5 space-y-1">
                <dt className="text-slate-500">Archivo de entorno</dt>
                <dd className="font-mono text-slate-900 break-all">{envPath}</dd>
              </div>
            ) : null}
            <div className="py-2.5 space-y-1">
              <dt className="text-slate-500">Destinos de red configurados</dt>
              <dd className="font-mono text-slate-900 tabular-nums">
                {config.endpoints.length} salidas · 0 puertos entrantes
              </dd>
            </div>
          </dl>

          <div className="pt-2 flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => onNavigate('systemd')}
              className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium rounded-md bg-slate-900 text-white hover:bg-slate-800 transition-colors whitespace-nowrap"
            >
              <span>Ver archivo .service</span>
              <ChevronRight className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
            <button
              type="button"
              onClick={() => onNavigate('instalador')}
              className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium rounded-md border border-slate-300 bg-white text-slate-700 hover:bg-slate-50 transition-colors whitespace-nowrap"
            >
              <span>Ver instalador .sh</span>
            </button>
          </div>
        </div>
      </div>

      {/* Checklist */}
      <section className="rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-4">
        <div className="flex flex-wrap items-baseline justify-between gap-2">
          <div>
            <h2 className="text-base font-semibold text-slate-900">
              Lista de verificación de despliegue
            </h2>
            <p className="text-xs text-slate-500 mt-0.5">
              Marca cada paso conforme lo completes en tu equipo o en el VPS.
            </p>
          </div>
          <span className="text-xs font-mono text-slate-600 tabular-nums">
            {completedSteps.length} de {CHECKLIST_ITEMS.length} completados
          </span>
        </div>

        <ul className="divide-y divide-slate-100">
          {CHECKLIST_ITEMS.map((item, idx) => {
            const checked = completedSteps.includes(item.id);
            return (
              <li
                key={item.id}
                className="py-3 flex items-start justify-between gap-4"
              >
                <label className="flex items-start gap-3 cursor-pointer flex-1 min-w-0">
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={() => onToggleStep(item.id)}
                    className="mt-1 h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700 shrink-0"
                  />
                  <span className="min-w-0">
                    <span
                      className={`block text-sm font-medium ${
                        checked ? 'text-slate-400 line-through' : 'text-slate-900'
                      }`}
                    >
                      <span className="font-mono text-xs text-slate-400 mr-2 tabular-nums">
                        {String(idx + 1).padStart(2, '0')}.
                      </span>
                      {item.title}
                    </span>
                    <span className="block text-xs text-slate-500 mt-0.5">
                      {item.detail}
                    </span>
                  </span>
                </label>

                <button
                  type="button"
                  onClick={() => onNavigate(item.section)}
                  className="text-xs font-medium text-teal-800 hover:underline whitespace-nowrap shrink-0 mt-0.5"
                >
                  Ir a sección
                </button>
              </li>
            );
          })}
        </ul>
      </section>
    </div>
  );
}
