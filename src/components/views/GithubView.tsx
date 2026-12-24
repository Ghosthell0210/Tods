import {DeployConfig} from '../../types/deploy';
import {
  generateGithubCommands,
  generateGitignore,
  generateMitLicense,
  generateReadme,
} from '../../utils/generators';
import {CodeViewer} from '../CodeViewer';

interface GithubViewProps {
  config: DeployConfig;
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
}

export function GithubView({config, onChange}: GithubViewProps) {
  const gitignore = generateGitignore();
  const license = generateMitLicense(config);
  const readme = generateReadme(config);
  const gitCmds = generateGithubCommands(config);

  return (
    <div className="space-y-8">
      <div className="space-y-2">
        <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
          Publicación en GitHub y documentación
        </h1>
        <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
          Genera <code className="font-mono text-slate-800">.gitignore</code>, licencia{' '}
          <code className="font-mono text-slate-800">MIT</code> y un{' '}
          <code className="font-mono text-slate-800">README.md</code> actualizado con{' '}
          <code className="font-mono text-slate-800">git clone</code>,{' '}
          <code className="font-mono text-slate-800">systemd</code> y requisitos de red.
        </p>
      </div>

      {/* Repo metadata form */}
      <div className="rounded-lg border border-slate-200 bg-white p-5 sm:p-6 space-y-5">
        <h2 className="text-base font-semibold text-slate-900">
          Datos del repositorio y licencia
        </h2>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Usuario u organización</span>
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

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Rama principal</span>
            <input
              type="text"
              value={config.githubBranch}
              onChange={(e) => onChange('githubBranch', e.target.value)}
              placeholder="main"
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Tag del Release</span>
            <input
              type="text"
              value={config.releaseTag}
              onChange={(e) => onChange('releaseTag', e.target.value)}
              placeholder="v1.0.0"
              spellCheck={false}
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Titular licencia MIT</span>
            <input
              type="text"
              value={config.licenseHolder}
              onChange={(e) => onChange('licenseHolder', e.target.value)}
              placeholder="Tu Nombre o Alias"
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm text-slate-900"
            />
          </label>

          <label className="block space-y-1.5">
            <span className="text-xs font-medium text-slate-700">Año</span>
            <input
              type="number"
              min={2000}
              max={2100}
              value={config.licenseYear}
              onChange={(e) =>
                onChange('licenseYear', Number(e.target.value) || new Date().getFullYear())
              }
              className="w-full h-10 px-3 rounded-md border border-slate-300 bg-white text-sm font-mono text-slate-900 tabular-nums"
            />
          </label>
        </div>

        <div className="pt-3 border-t border-slate-200 flex flex-wrap gap-x-6 gap-y-2.5">
          <label className="flex items-center gap-2.5 text-sm text-slate-800">
            <input
              type="checkbox"
              checked={config.includeZipInReadme}
              onChange={(e) => onChange('includeZipInReadme', e.target.checked)}
              className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
            />
            <span>Incluir opción de descarga .zip en el README</span>
          </label>
          <label className="flex items-center gap-2.5 text-sm text-slate-800">
            <input
              type="checkbox"
              checked={config.includeDockerInReadme}
              onChange={(e) => onChange('includeDockerInReadme', e.target.checked)}
              className="h-4 w-4 rounded border-slate-300 text-teal-700 focus:ring-teal-700"
            />
            <span>Incluir sección de Docker Compose en el README</span>
          </label>
        </div>
      </div>

      {/* Git commands */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <CodeViewer
          title="Subir usando Git (HTTPS)"
          languageLabel="bash"
          description="Si Git pide contraseña, usa un Personal Access Token (o cambia el remoto a SSH). No guardes el token en archivos del repo."
          content={gitCmds.initPush}
          showLineNumbers={false}
          compact
        />
        <CodeViewer
          title="Alternativa con GitHub CLI (gh)"
          languageLabel="bash"
          description="Crea el repositorio público y hace push en un solo paso."
          content={`${gitCmds.ghCli}\n\n# Crear etiqueta de release:\n${gitCmds.releaseNotes}`}
          showLineNumbers={false}
          compact
        />
      </div>

      {/* Files */}
      <CodeViewer
        title="README.md"
        filename="README.md"
        languageLabel="Markdown"
        description="Documentación sincronizada con los puertos, rutas y opciones configuradas."
        content={readme}
      />

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <CodeViewer
          title=".gitignore"
          filename=".gitignore"
          languageLabel="text"
          description="Protege tu repositorio de subir __pycache__, .venv, .env o logs."
          content={gitignore}
          compact
        />
        <CodeViewer
          title="LICENSE"
          filename="LICENSE"
          languageLabel="MIT"
          description="Texto estándar de la licencia MIT con titular y año configurados."
          content={license}
          compact
        />
      </div>
    </div>
  );
}
