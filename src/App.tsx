/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import {useEffect, useMemo, useState} from 'react';
import {Check, Download, Menu} from 'lucide-react';
import {NAV_ITEMS, Sidebar} from './components/Sidebar';
import {DockerView} from './components/views/DockerView';
import {GithubView} from './components/views/GithubView';
import {InstallerView} from './components/views/InstallerView';
import {NetworkTurnView} from './components/views/NetworkTurnView';
import {OverviewConfigView} from './components/views/OverviewConfigView';
import {SystemdView} from './components/views/SystemdView';
import {WizardView} from './components/views/WizardView';
import {
  CHECKLIST_ITEMS,
  DEFAULT_CONFIG,
  DeployConfig,
  SectionId,
} from './types/deploy';
import {downloadArtifactsZip} from './utils/download';
import {
  generateAllArtifacts,
  generateQuickGuideText,
} from './utils/generators';
import {validateConfig} from './utils/validation';

const CONFIG_STORAGE_KEY = 'rtcvpn_deploy_config_v1';
const CHECKLIST_STORAGE_KEY = 'rtcvpn_deploy_checklist_v1';

function loadInitialConfig(): DeployConfig {
  try {
    const raw = window.localStorage.getItem(CONFIG_STORAGE_KEY);
    if (!raw) return DEFAULT_CONFIG;
    const parsed = JSON.parse(raw) as Partial<DeployConfig>;
    return {
      ...DEFAULT_CONFIG,
      ...parsed,
      endpoints:
        Array.isArray(parsed.endpoints) && parsed.endpoints.length > 0
          ? parsed.endpoints
          : DEFAULT_CONFIG.endpoints,
    };
  } catch {
    return DEFAULT_CONFIG;
  }
}

function loadInitialChecklist(): string[] {
  try {
    const raw = window.localStorage.getItem(CHECKLIST_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    const validIds = new Set(CHECKLIST_ITEMS.map((item) => item.id));
    return parsed.filter((id): id is string => typeof id === 'string' && validIds.has(id));
  } catch {
    return [];
  }
}

export default function App() {
  const [config, setConfig] = useState<DeployConfig>(loadInitialConfig);
  const [completedSteps, setCompletedSteps] = useState<string[]>(loadInitialChecklist);
  const [activeSection, setActiveSection] = useState<SectionId>('asistente');
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [zipState, setZipState] = useState<'idle' | 'building' | 'done' | 'error'>('idle');

  useEffect(() => {
    try {
      window.localStorage.setItem(CONFIG_STORAGE_KEY, JSON.stringify(config));
    } catch {
      // Ignorar si localStorage está bloqueado
    }
  }, [config]);

  useEffect(() => {
    try {
      window.localStorage.setItem(CHECKLIST_STORAGE_KEY, JSON.stringify(completedSteps));
    } catch {
      // Ignorar si localStorage está bloqueado
    }
  }, [completedSteps]);

  const issues = useMemo(() => validateConfig(config), [config]);

  const issueCountBySection = useMemo(() => {
    const map: Record<SectionId, {errors: number; warnings: number}> = {
      asistente: {errors: 0, warnings: 0},
      parametros: {errors: 0, warnings: 0},
      systemd: {errors: 0, warnings: 0},
      instalador: {errors: 0, warnings: 0},
      red: {errors: 0, warnings: 0},
      docker: {errors: 0, warnings: 0},
      github: {errors: 0, warnings: 0},
    };
    for (const issue of issues) {
      if (issue.severity === 'error') {
        map[issue.section].errors += 1;
      } else {
        map[issue.section].warnings += 1;
      }
    }
    return map;
  }, [issues]);

  const handleFieldChange = <K extends keyof DeployConfig>(
    key: K,
    value: DeployConfig[K],
  ) => {
    setConfig((prev) => ({...prev, [key]: value}));
  };

  const handleToggleStep = (id: string) => {
    setCompletedSteps((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id],
    );
  };

  const handleSelectSection = (section: SectionId) => {
    setActiveSection(section);
    window.scrollTo({top: 0, behavior: 'auto'});
  };

  const handleResetAll = () => {
    setConfig(DEFAULT_CONFIG);
    setCompletedSteps([]);
    try {
      window.localStorage.removeItem(CONFIG_STORAGE_KEY);
      window.localStorage.removeItem(CHECKLIST_STORAGE_KEY);
    } catch {
      // Ignorar
    }
  };

  const handleDownloadZip = async () => {
    setZipState('building');
    try {
      const artifacts = generateAllArtifacts(config);
      const guide = generateQuickGuideText(config);
      const slug = (config.githubRepo.trim() || 'rtcvpn-server').replace(
        /[^a-zA-Z0-9._-]/g,
        '-',
      );
      await downloadArtifactsZip(`${slug}-despliegue.zip`, artifacts, guide);
      setZipState('done');
      window.setTimeout(() => setZipState('idle'), 2200);
    } catch {
      setZipState('error');
      window.setTimeout(() => setZipState('idle'), 3000);
    }
  };

  const activeNav = NAV_ITEMS.find((n) => n.id === activeSection) ?? NAV_ITEMS[0];

  return (
    <div className="min-h-screen flex bg-slate-50 text-slate-900">
      <Sidebar
        activeSection={activeSection}
        onSelect={handleSelectSection}
        completedCount={completedSteps.length}
        totalChecklist={CHECKLIST_ITEMS.length}
        issueCountBySection={issueCountBySection}
        onResetAll={handleResetAll}
        mobileOpen={mobileMenuOpen}
        onCloseMobile={() => setMobileMenuOpen(false)}
      />

      <div className="flex-1 min-w-0 flex flex-col">
        <header className="sticky top-0 z-30 h-16 bg-white/95 backdrop-blur border-b border-slate-200 px-4 sm:px-6 lg:px-8 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={() => setMobileMenuOpen(true)}
              className="lg:hidden p-2 -ml-2 rounded-md text-slate-600 hover:text-slate-900 hover:bg-slate-100"
              aria-label="Abrir navegación"
            >
              <Menu className="w-5 h-5" aria-hidden="true" />
            </button>

            <div className="flex items-center gap-2 text-sm min-w-0">
              <span className="hidden sm:inline text-slate-500 whitespace-nowrap">
                Despliegue VPS
              </span>
              <span className="hidden sm:inline text-slate-300" aria-hidden="true">
                /
              </span>
              <span className="font-semibold text-slate-900 truncate">
                {activeNav.label}
              </span>
            </div>
          </div>

          <div className="flex items-center gap-3 shrink-0">
            <button
              type="button"
              onClick={handleDownloadZip}
              disabled={zipState === 'building'}
              className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium rounded-md bg-teal-700 text-white hover:bg-teal-800 disabled:opacity-60 transition-colors whitespace-nowrap shrink-0"
            >
              {zipState === 'done' ? (
                <>
                  <Check className="w-3.5 h-3.5" aria-hidden="true" />
                  <span>Paquete descargado</span>
                </>
              ) : zipState === 'error' ? (
                <span>Error al generar ZIP</span>
              ) : (
                <>
                  <Download className="w-3.5 h-3.5" aria-hidden="true" />
                  <span>
                    {zipState === 'building'
                      ? 'Generando...'
                      : 'Descargar paquete (.zip)'}
                  </span>
                </>
              )}
            </button>
          </div>
        </header>

        <main className="flex-1 px-4 sm:px-6 lg:px-8 py-8 max-w-5xl w-full mx-auto">
          {activeSection === 'asistente' ? (
            <WizardView
              config={config}
              completedSteps={completedSteps}
              onChange={handleFieldChange}
              onToggleStep={handleToggleStep}
              onNavigate={handleSelectSection}
              onDownloadZip={handleDownloadZip}
            />
          ) : null}

          {activeSection === 'parametros' ? (
            <OverviewConfigView
              config={config}
              issues={issues}
              completedSteps={completedSteps}
              onChange={handleFieldChange}
              onToggleStep={handleToggleStep}
              onNavigate={handleSelectSection}
            />
          ) : null}

          {activeSection === 'systemd' ? (
            <SystemdView config={config} onChange={handleFieldChange} />
          ) : null}

          {activeSection === 'instalador' ? (
            <InstallerView config={config} onChange={handleFieldChange} />
          ) : null}

          {activeSection === 'red' ? (
            <NetworkTurnView config={config} onChange={handleFieldChange} />
          ) : null}

          {activeSection === 'docker' ? (
            <DockerView config={config} onChange={handleFieldChange} />
          ) : null}

          {activeSection === 'github' ? (
            <GithubView config={config} onChange={handleFieldChange} />
          ) : null}
        </main>

        <footer className="border-t border-slate-200 px-4 sm:px-6 lg:px-8 py-4 text-xs text-slate-500">
          <div className="max-w-5xl mx-auto flex flex-wrap items-center justify-between gap-2">
            <span>Generación local en el navegador · Ningún dato se envía a servidores externos.</span>
            <span className="font-mono tabular-nums">
              {config.distro === 'ubuntu' ? 'Ubuntu' : 'Debian'} · systemd · Python {config.pythonMinVersion}+
            </span>
          </div>
        </footer>
      </div>
    </div>
  );
}
