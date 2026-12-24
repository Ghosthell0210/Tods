import {useState} from 'react';
import {Plus, RotateCcw, Trash2} from 'lucide-react';
import {
  DEFAULT_ENDPOINTS,
  DeployConfig,
  EndpointProtocol,
  NetworkEndpoint,
} from '../../types/deploy';
import {generateNetworkCheckScript} from '../../utils/generators';
import {CodeViewer} from '../CodeViewer';
import {NetworkDiagram} from '../NetworkDiagram';

interface NetworkTurnViewProps {
  config: DeployConfig;
  onChange: <K extends keyof DeployConfig>(key: K, value: DeployConfig[K]) => void;
}

export function NetworkTurnView({config, onChange}: NetworkTurnViewProps) {
  const [newLabel, setNewLabel] = useState('');
  const [newHost, setNewHost] = useState('');
  const [newPort, setNewPort] = useState('443');
  const [newProtocol, setNewProtocol] = useState<EndpointProtocol>('TCP');
  const [newPurpose, setNewPurpose] = useState('');
  const [formError, setFormError] = useState('');

  const checkScript = generateNetworkCheckScript(config);

  const handleAddEndpoint = (e: React.FormEvent) => {
    e.preventDefault();
    const label = newLabel.trim();
    const host = newHost.trim();
    const port = Number(newPort);

    if (!label || !host) {
      setFormError('Completa el nombre y el host o IP del destino.');
      return;
    }
    if (!Number.isInteger(port) || port < 1 || port > 65535) {
      setFormError('El puerto debe ser un entero entre 1 y 65535.');
      return;
    }

    setFormError('');
    const next: NetworkEndpoint = {
      id: `custom-${Date.now()}`,
      label,
      host,
      port,
      protocol: newProtocol,
      purpose: newPurpose.trim() || 'Destino saliente personalizado.',
      required: false,
    };

    onChange('endpoints', [...config.endpoints, next]);
    setNewLabel('');
    setNewHost('');
    setNewPort('443');
    setNewProtocol('TCP');
    setNewPurpose('');
  };

  const handleRemove = (id: string) => {
    onChange(
      'endpoints',
      config.endpoints.filter((ep) => ep.id !== id),
    );
  };

  const handleUpdateEndpoint = (
    id: string,
    patch: Partial<NetworkEndpoint>,
  ) => {
    onChange(
      'endpoints',
      config.endpoints.map((ep) => (ep.id === id ? {...ep, ...patch} : ep)),
    );
  };

  const handleRestoreDefaults = () => {
    onChange('endpoints', DEFAULT_ENDPOINTS);
  };

  return (
    <div className="space-y-8">
      <div className="space-y-2">
        <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 headline-balance">
          Guía de red y verificación TURN
        </h1>
        <p className="text-sm sm:text-base text-slate-600 max-w-2xl">
          Tu VPS no necesita abrir puertos entrantes. Solo debes confirmar que el proveedor no
          bloquee tráfico saliente hacia los destinos de autenticación, XMPP y TURN (especialmente UDP{' '}
          <span className="font-mono tabular-nums text-slate-800">3478</span>).
        </p>
      </div>

      <NetworkDiagram endpoints={config.endpoints} serviceName={config.serviceName} />

      {/* Endpoints table */}
      <section className="rounded-lg border border-slate-200 bg-white overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 px-5 py-4 border-b border-slate-200">
          <div>
            <h2 className="text-base font-semibold text-slate-900">
              Destinos salientes configurados
            </h2>
            <p className="text-xs text-slate-500 mt-0.5">
              Edita un host o puerto aquí para actualizar el diagrama,{' '}
              <code className="font-mono">check_network.sh</code> y el <code className="font-mono">README.md</code>.
            </p>
          </div>

          <button
            type="button"
            onClick={handleRestoreDefaults}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md border border-slate-300 bg-white text-slate-700 hover:bg-slate-50 transition-colors whitespace-nowrap shrink-0"
          >
            <RotateCcw className="w-3.5 h-3.5" aria-hidden="true" />
            <span>Restaurar destinos</span>
          </button>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm border-collapse min-w-[680px]">
            <thead>
              <tr className="border-b border-slate-200 bg-slate-50 text-xs font-medium text-slate-600">
                <th className="py-2.5 px-4">Servicio</th>
                <th className="py-2.5 px-4">Host o IP</th>
                <th className="py-2.5 px-4 text-right w-24">Puerto</th>
                <th className="py-2.5 px-4 w-32">Protocolo</th>
                <th className="py-2.5 px-4">Propósito</th>
                <th className="py-2.5 px-4 w-16 text-right">Acción</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {config.endpoints.map((ep) => (
                <tr key={ep.id} className="hover:bg-slate-50/70">
                  <td className="py-2.5 px-4 font-medium text-slate-900">
                    {ep.label}
                  </td>
                  <td className="py-2.5 px-4">
                    <input
                      type="text"
                      value={ep.host}
                      onChange={(e) => handleUpdateEndpoint(ep.id, {host: e.target.value})}
                      aria-label={`Host de ${ep.label}`}
                      spellCheck={false}
                      className="w-full max-w-[200px] h-8 px-2 rounded border border-transparent hover:border-slate-300 focus:border-teal-700 bg-transparent focus:bg-white font-mono text-xs text-slate-800"
                    />
                  </td>
                  <td className="py-2.5 px-4 text-right">
                    <input
                      type="number"
                      min={1}
                      max={65535}
                      value={ep.port}
                      onChange={(e) =>
                        handleUpdateEndpoint(ep.id, {
                          port: Math.max(1, Math.min(65535, Number(e.target.value) || 1)),
                        })
                      }
                      aria-label={`Puerto de ${ep.label}`}
                      className="w-20 h-8 px-2 text-right rounded border border-transparent hover:border-slate-300 focus:border-teal-700 bg-transparent focus:bg-white font-mono text-xs text-slate-800 tabular-nums"
                    />
                  </td>
                  <td className="py-2.5 px-4">
                    <select
                      value={ep.protocol}
                      onChange={(e) =>
                        handleUpdateEndpoint(ep.id, {
                          protocol: e.target.value as EndpointProtocol,
                        })
                      }
                      aria-label={`Protocolo de ${ep.label}`}
                      className="h-8 px-2 rounded border border-slate-200 bg-white font-mono text-xs text-slate-800"
                    >
                      <option value="TCP">TCP</option>
                      <option value="UDP">UDP</option>
                      <option value="UDP/TCP">UDP/TCP</option>
                    </select>
                  </td>
                  <td className="py-2.5 px-4 text-xs text-slate-600">{ep.purpose}</td>
                  <td className="py-2.5 px-4 text-right">
                    <button
                      type="button"
                      onClick={() => handleRemove(ep.id)}
                      disabled={config.endpoints.length <= 1}
                      className="p-1.5 rounded text-slate-400 hover:text-red-700 hover:bg-red-50 disabled:opacity-30 disabled:cursor-not-allowed transition-colors"
                      aria-label={`Eliminar ${ep.label}`}
                    >
                      <Trash2 className="w-4 h-4" aria-hidden="true" />
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        {/* Add endpoint form */}
        <form
          onSubmit={handleAddEndpoint}
          className="px-5 py-4 border-t border-slate-200 bg-slate-50/70 space-y-3"
        >
          <div className="text-xs font-semibold text-slate-700">
            Agregar otro destino saliente
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-12 gap-3 items-end">
            <label className="sm:col-span-3 block space-y-1">
              <span className="text-[11px] text-slate-600">Nombre</span>
              <input
                type="text"
                value={newLabel}
                onChange={(e) => setNewLabel(e.target.value)}
                placeholder="TURN respaldo"
                className="w-full h-9 px-2.5 rounded-md border border-slate-300 bg-white text-xs text-slate-900"
              />
            </label>
            <label className="sm:col-span-3 block space-y-1">
              <span className="text-[11px] text-slate-600">Host o IP</span>
              <input
                type="text"
                value={newHost}
                onChange={(e) => setNewHost(e.target.value)}
                placeholder="turn.ejemplo.com"
                spellCheck={false}
                className="w-full h-9 px-2.5 rounded-md border border-slate-300 bg-white text-xs font-mono text-slate-900"
              />
            </label>
            <label className="sm:col-span-2 block space-y-1">
              <span className="text-[11px] text-slate-600">Puerto</span>
              <input
                type="number"
                min={1}
                max={65535}
                value={newPort}
                onChange={(e) => setNewPort(e.target.value)}
                className="w-full h-9 px-2.5 rounded-md border border-slate-300 bg-white text-xs font-mono text-slate-900 tabular-nums"
              />
            </label>
            <label className="sm:col-span-2 block space-y-1">
              <span className="text-[11px] text-slate-600">Protocolo</span>
              <select
                value={newProtocol}
                onChange={(e) => setNewProtocol(e.target.value as EndpointProtocol)}
                className="w-full h-9 px-2.5 rounded-md border border-slate-300 bg-white text-xs font-mono text-slate-900"
              >
                <option value="TCP">TCP</option>
                <option value="UDP">UDP</option>
                <option value="UDP/TCP">UDP/TCP</option>
              </select>
            </label>
            <div className="sm:col-span-2">
              <button
                type="submit"
                className="w-full h-9 inline-flex items-center justify-center gap-1.5 px-3 rounded-md bg-slate-900 text-white text-xs font-medium hover:bg-slate-800 transition-colors whitespace-nowrap"
              >
                <Plus className="w-3.5 h-3.5" aria-hidden="true" />
                <span>Agregar</span>
              </button>
            </div>
          </div>
          <label className="block space-y-1">
            <span className="text-[11px] text-slate-600">Propósito (opcional)</span>
            <input
              type="text"
              value={newPurpose}
              onChange={(e) => setNewPurpose(e.target.value)}
              placeholder="Descripción breve para el README"
              className="w-full h-9 px-2.5 rounded-md border border-slate-300 bg-white text-xs text-slate-900"
            />
          </label>
          {formError ? (
            <p className="text-xs text-red-700 font-medium">{formError}</p>
          ) : null}
        </form>
      </section>

      {/* Diagnostic note */}
      <div className="rounded-lg border border-slate-200 bg-white p-5 space-y-2 text-sm text-slate-700">
        <h3 className="text-sm font-semibold text-slate-900">
          Por qué la prueba se ejecuta desde el VPS
        </h3>
        <p className="text-xs leading-relaxed text-slate-600">
          Un navegador no puede verificar tráfico UDP ni confirmar si el proveedor de hosting (por ejemplo, plataformas PaaS gratuitas)
          bloquea el puerto saliente <code className="font-mono">3478</code>. El script{' '}
          <code className="font-mono">check_network.sh</code> usa únicamente la librería estándar de Python 3 y envía una solicitud{' '}
          STUN Binding real (RFC 5389) por UDP para comprobar respuesta efectiva del servidor TURN.
        </p>
      </div>

      {/* Diagnostic script */}
      <CodeViewer
        title="check_network.sh"
        filename="check_network.sh"
        languageLabel="bash + python3"
        description="Ejecútalo en el VPS con: bash check_network.sh"
        content={checkScript}
      />
    </div>
  );
}
