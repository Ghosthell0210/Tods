import {NetworkEndpoint} from '../types/deploy';

interface NetworkDiagramProps {
  endpoints: NetworkEndpoint[];
  serviceName: string;
}

export function NetworkDiagram({endpoints, serviceName}: NetworkDiagramProps) {
  const visible = endpoints.slice(0, 4);
  const rowCount = Math.max(visible.length, 1);
  const height = Math.max(240, 72 + rowCount * 66);
  const centerY = height / 2;

  return (
    <div className="rounded-lg border border-slate-200 bg-white p-5">
      <div className="flex flex-wrap items-baseline justify-between gap-2 mb-4">
        <h3 className="text-sm font-semibold text-slate-900">
          Flujo de red saliente (sin puertos entrantes)
        </h3>
        <span className="text-xs text-slate-500">
          VPS Ubuntu/Debian · Solo conexiones iniciadas desde el servidor
        </span>
      </div>

      <div className="w-full overflow-x-auto">
        <svg
          viewBox={`0 0 860 ${height}`}
          className="w-full min-w-[640px] h-auto block"
          role="img"
          aria-label="Diagrama de conexiones salientes desde el VPS hacia los destinos de toDus y servidor TURN"
        >
          <defs>
            <marker
              id="arrow-teal"
              viewBox="0 0 10 10"
              refX="9"
              refY="5"
              markerWidth="7"
              markerHeight="7"
              orient="auto-start-reverse"
            >
              <path d="M 0 1 L 10 5 L 0 9 z" fill="#0f766e" />
            </marker>
          </defs>

          {/* VPS box */}
          <rect
            x="24"
            y={centerY - 58}
            width="210"
            height="116"
            rx="8"
            fill="#f8fafc"
            stroke="#0f172a"
            strokeWidth="1.5"
          />
          <text
            x="44"
            y={centerY - 24}
            fill="#0f766e"
            fontSize="11"
            fontWeight="600"
            fontFamily="DM Sans, sans-serif"
          >
            VPS Linux (systemd)
          </text>
          <text
            x="44"
            y={centerY + 2}
            fill="#0f172a"
            fontSize="15"
            fontWeight="700"
            fontFamily="JetBrains Mono, monospace"
          >
            {serviceName || 'rtcvpn'}.service
          </text>
          <text
            x="44"
            y={centerY + 28}
            fill="#475569"
            fontSize="12"
            fontFamily="DM Sans, sans-serif"
          >
            rtcvpn_server.py
          </text>
          <text
            x="44"
            y={centerY + 46}
            fill="#64748b"
            fontSize="11"
            fontFamily="DM Sans, sans-serif"
          >
            0 puertos entrantes abiertos
          </text>

          {/* Outbound Firewall Divider */}
          <rect
            x="286"
            y="24"
            width="106"
            height={height - 48}
            rx="8"
            fill="#f1f5f9"
            stroke="#cbd5e1"
            strokeDasharray="4 4"
            strokeWidth="1.25"
          />
          <text
            x="339"
            y={centerY - 8}
            textAnchor="middle"
            fill="#334155"
            fontSize="11"
            fontWeight="600"
            fontFamily="DM Sans, sans-serif"
          >
            Firewall
          </text>
          <text
            x="339"
            y={centerY + 10}
            textAnchor="middle"
            fill="#64748b"
            fontSize="11"
            fontFamily="DM Sans, sans-serif"
          >
            Salida TCP/UDP
          </text>

          {/* Connections from VPS to Firewall */}
          <line
            x1="234"
            y1={centerY}
            x2="284"
            y2={centerY}
            stroke="#0f766e"
            strokeWidth="2"
            markerEnd="url(#arrow-teal)"
          />

          {/* Endpoint cards & arrows */}
          {visible.map((ep, idx) => {
            const spacing = (height - 48) / rowCount;
            const yCenter = 24 + spacing * idx + spacing / 2;
            const boxY = yCenter - 26;

            return (
              <g key={ep.id}>
                <path
                  d={`M 392 ${centerY} C 435 ${centerY}, 435 ${yCenter}, 498 ${yCenter}`}
                  fill="none"
                  stroke="#0f766e"
                  strokeWidth="1.75"
                  markerEnd="url(#arrow-teal)"
                />
                <rect
                  x="412"
                  y={yCenter - 11}
                  width="68"
                  height="20"
                  rx="4"
                  fill="#ffffff"
                  stroke="#cbd5e1"
                  strokeWidth="1"
                />
                <text
                  x="446"
                  y={yCenter + 3}
                  textAnchor="middle"
                  fill="#0f172a"
                  fontSize="10.5"
                  fontWeight="600"
                  fontFamily="JetBrains Mono, monospace"
                >
                  {ep.protocol}
                </text>

                <rect
                  x="504"
                  y={boxY}
                  width="332"
                  height="52"
                  rx="8"
                  fill="#ffffff"
                  stroke="#cbd5e1"
                  strokeWidth="1.25"
                />
                <text
                  x="522"
                  y={yCenter - 5}
                  fill="#0f172a"
                  fontSize="13"
                  fontWeight="600"
                  fontFamily="DM Sans, sans-serif"
                >
                  {ep.label}
                </text>
                <text
                  x="522"
                  y={yCenter + 15}
                  fill="#0f766e"
                  fontSize="12"
                  fontWeight="500"
                  fontFamily="JetBrains Mono, monospace"
                >
                  {ep.host}:{ep.port}
                </text>
              </g>
            );
          })}
        </svg>
      </div>
      {endpoints.length > 4 ? (
        <p className="mt-3 text-xs text-slate-500">
          Mostrando los primeros 4 destinos en el diagrama; los {endpoints.length} destinos configurados aparecen en la tabla inferior y en <code className="font-mono">check_network.sh</code>.
        </p>
      ) : null}
    </div>
  );
}
