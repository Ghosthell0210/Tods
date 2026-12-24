export type SectionId =
  | 'asistente'
  | 'parametros'
  | 'systemd'
  | 'instalador'
  | 'red'
  | 'docker'
  | 'github';

export type VpsDistro = 'ubuntu' | 'debian';
export type UploadMethod = 'git' | 'scp';
export type RestartPolicy = 'always' | 'on-failure' | 'unless-stopped';
export type DockerNetworkMode = 'bridge' | 'host';
export type EndpointProtocol = 'TCP' | 'UDP' | 'UDP/TCP';
export type ValidationSeverity = 'error' | 'warning';

export interface NetworkEndpoint {
  id: string;
  label: string;
  host: string;
  port: number;
  protocol: EndpointProtocol;
  purpose: string;
  required: boolean;
}

export interface DeployConfig {
  // VPS & systemd
  distro: VpsDistro;
  linuxUser: string;
  customInstallDir: string;
  useCustomInstallDir: boolean;
  serviceName: string;
  serviceDescription: string;
  serverNumber: string;
  useEnvironmentFile: boolean;
  venvDirName: string;
  pythonBin: string;
  entryScript: string;
  restartPolicy: 'always' | 'on-failure';
  restartSec: number;
  enableHardening: boolean;
  enableUnbufferedPython: boolean;
  uploadMethod: UploadMethod;
  sshHost: string;
  sshPort: number;
  localFolderName: string;
  pythonMinVersion: '3.10' | '3.11';
  interactiveInstaller: boolean;

  // Network / TURN
  endpoints: NetworkEndpoint[];

  // Docker
  dockerImageName: string;
  dockerImageTag: string;
  dockerContainerName: string;
  dockerRestartPolicy: RestartPolicy;
  dockerNetworkMode: DockerNetworkMode;
  dockerPythonVersion: '3.11-slim' | '3.12-slim';

  // GitHub & Docs
  githubUser: string;
  githubRepo: string;
  githubBranch: string;
  releaseTag: string;
  licenseHolder: string;
  licenseYear: number;
  includeZipInReadme: boolean;
  includeDockerInReadme: boolean;
}

export interface ValidationIssue {
  field: string;
  severity: ValidationSeverity;
  message: string;
  section: SectionId;
}

export interface ChecklistItem {
  id: string;
  title: string;
  detail: string;
  section: SectionId;
}

export interface GeneratedArtifact {
  id: string;
  filename: string;
  zipPath: string;
  language: string;
  content: string;
  description: string;
  executable?: boolean;
}

export const DEFAULT_ENDPOINTS: NetworkEndpoint[] = [
  {
    id: 'auth',
    label: 'Autenticación toDus',
    host: 'auth.todus.cu',
    port: 443,
    protocol: 'TCP',
    purpose: 'Handshake HTTPS y obtención de credenciales de sesión.',
    required: true,
  },
  {
    id: 'xmpp',
    label: 'Señalización XMPP',
    host: 'im.todus.cu',
    port: 1756,
    protocol: 'TCP',
    purpose: 'Canal persistente XMPP para llamadas (CALL, OFFER, ANSWER).',
    required: true,
  },
  {
    id: 'turn',
    label: 'Servidor TURN',
    host: '152.207.206.92',
    port: 3478,
    protocol: 'UDP/TCP',
    purpose: 'Retransmisión de paquetes RTC/UDP y negociación ICE.',
    required: true,
  },
];

export const DEFAULT_CONFIG: DeployConfig = {
  distro: 'ubuntu',
  linuxUser: 'ubuntu',
  customInstallDir: '/opt/rtcvpn-server',
  useCustomInstallDir: false,
  serviceName: 'rtcvpn',
  serviceDescription: 'rtcvpn-server para toDus VPN',
  serverNumber: '53XXXXXXXX',
  useEnvironmentFile: true,
  venvDirName: '.venv',
  pythonBin: 'python3',
  entryScript: 'rtcvpn_server.py',
  restartPolicy: 'always',
  restartSec: 5,
  enableHardening: true,
  enableUnbufferedPython: true,
  uploadMethod: 'git',
  sshHost: 'IP_DE_TU_VPS',
  sshPort: 22,
  localFolderName: 'Tofu-vpn',
  pythonMinVersion: '3.10',
  interactiveInstaller: true,

  endpoints: DEFAULT_ENDPOINTS,

  dockerImageName: 'rtcvpn-server',
  dockerImageTag: '1.0.0',
  dockerContainerName: 'rtcvpn-server',
  dockerRestartPolicy: 'unless-stopped',
  dockerNetworkMode: 'bridge',
  dockerPythonVersion: '3.11-slim',

  githubUser: 'TU_USUARIO',
  githubRepo: 'rtcvpn-server',
  githubBranch: 'main',
  releaseTag: 'v1.0.0',
  licenseHolder: 'Tu Nombre o Alias',
  licenseYear: new Date().getFullYear(),
  includeZipInReadme: true,
  includeDockerInReadme: true,
};

export const CHECKLIST_ITEMS: ChecklistItem[] = [
  {
    id: 'repo-clean',
    title: 'Preparar archivos locales sin credenciales',
    detail: 'Verificar .gitignore, LICENSE y confirmar que no hay tokens ni números reales en el código.',
    section: 'github',
  },
  {
    id: 'github-push',
    title: 'Subir repositorio a GitHub y crear Release',
    detail: 'Ejecutar git push en la rama principal y publicar la etiqueta inicial con el código.',
    section: 'github',
  },
  {
    id: 'turn-network',
    title: 'Comprobar tráfico saliente desde el VPS',
    detail: 'Ejecutar check_network.sh y validar acceso a auth.todus.cu:443, im.todus.cu:1756 y TURN 3478.',
    section: 'red',
  },
  {
    id: 'upload-vps',
    title: 'Transferir código al VPS',
    detail: 'Clonar con git clone o subir la carpeta por SCP hacia la ruta resuelta del proyecto.',
    section: 'instalador',
  },
  {
    id: 'run-installer',
    title: 'Instalar dependencias y entorno virtual',
    detail: 'Ejecutar install.sh o crear .venv e instalar requirements.txt con Python 3.10+.',
    section: 'instalador',
  },
  {
    id: 'systemd-verify',
    title: 'Confirmar conexión XMPP en journalctl',
    detail: 'Verificar el mensaje [xmpp] conectado como <numero>@im.todus.cu/..._Server en el registro.',
    section: 'systemd',
  },
];
