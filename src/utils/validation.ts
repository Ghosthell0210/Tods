import {DeployConfig, ValidationIssue} from '../types/deploy';

export function resolveHomeDir(linuxUser: string): string {
  const clean = linuxUser.trim() || 'ubuntu';
  if (clean === 'root') {
    return '/root';
  }
  return `/home/${clean}`;
}

export function resolveInstallDir(config: DeployConfig): string {
  if (config.useCustomInstallDir && config.customInstallDir.trim()) {
    return config.customInstallDir.trim().replace(/\/+$/, '');
  }
  const repoDir = config.githubRepo.trim() || 'rtcvpn-server';
  return `${resolveHomeDir(config.linuxUser)}/${repoDir}`;
}

export function resolveVenvPath(config: DeployConfig): string {
  const base = resolveInstallDir(config);
  const venv = config.venvDirName.trim() || '.venv';
  return `${base}/${venv.replace(/^\/+|\/+$/g, '')}`;
}

export function resolveEnvFilePath(config: DeployConfig): string {
  const service = config.serviceName.trim() || 'rtcvpn';
  return `/etc/${service}/${service}.env`;
}

export function resolveServiceFilePath(config: DeployConfig): string {
  const service = config.serviceName.trim() || 'rtcvpn';
  return `/etc/systemd/system/${service}.service`;
}

export function isPlaceholderNumber(num: string): boolean {
  const trimmed = num.trim();
  return /^53[xX*]{4,8}$/.test(trimmed) || trimmed.toUpperCase().includes('NUMERO');
}

export function isValidServerNumber(num: string): boolean {
  return /^53\d{8}$/.test(num.trim());
}

export function isPlaceholderGithubUser(user: string): boolean {
  return user.trim().toUpperCase() === 'TU_USUARIO' || !user.trim();
}

export function isPlaceholderSshHost(host: string): boolean {
  const t = host.trim().toUpperCase();
  return t === 'IP_DE_TU_VPS' || t === '' || t === 'TU_VPS';
}

export function validateConfig(config: DeployConfig): ValidationIssue[] {
  const issues: ValidationIssue[] = [];

  const user = config.linuxUser.trim();
  if (!/^[a-z_][a-z0-9_-]{0,31}$/.test(user)) {
    issues.push({
      field: 'linuxUser',
      severity: 'error',
      message: 'El usuario Linux debe comenzar con letra minúscula o guion bajo y no contener espacios.',
      section: 'parametros',
    });
  }

  const installDir = resolveInstallDir(config);
  if (!installDir.startsWith('/') || /[\s$`"';&|]/.test(installDir)) {
    issues.push({
      field: 'customInstallDir',
      severity: installDir.startsWith('/') ? 'warning' : 'error',
      message: installDir.startsWith('/')
        ? 'La ruta contiene espacios o caracteres especiales; se escaparán en los scripts, pero se recomienda evitarlos.'
        : 'La ruta de instalación debe ser una ruta absoluta que empiece por /.',
      section: 'parametros',
    });
  }

  const serviceName = config.serviceName.trim();
  if (!/^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,47}$/.test(serviceName)) {
    issues.push({
      field: 'serviceName',
      severity: 'error',
      message: 'El nombre del servicio systemd solo puede usar letras, números, puntos, guiones o guiones bajos.',
      section: 'parametros',
    });
  }

  const serverNum = config.serverNumber.trim();
  if (!serverNum) {
    issues.push({
      field: 'serverNumber',
      severity: 'error',
      message: 'Indica un número de servidor o mantén el marcador 53XXXXXXXX.',
      section: 'parametros',
    });
  } else if (isPlaceholderNumber(serverNum)) {
    issues.push({
      field: 'serverNumber',
      severity: 'warning',
      message: 'Sigues usando el marcador 53XXXXXXXX. Reemplázalo en el VPS antes de iniciar el servicio.',
      section: 'parametros',
    });
  } else if (!isValidServerNumber(serverNum)) {
    issues.push({
      field: 'serverNumber',
      severity: 'error',
      message: 'El número debe tener exactamente 10 dígitos y comenzar con 53 (ejemplo: 53XXXXXXXX).',
      section: 'parametros',
    });
  }

  if (config.restartSec < 1 || config.restartSec > 300 || !Number.isFinite(config.restartSec)) {
    issues.push({
      field: 'restartSec',
      severity: 'error',
      message: 'El tiempo de espera de reinicio debe estar entre 1 y 300 segundos.',
      section: 'systemd',
    });
  }

  if (config.sshPort < 1 || config.sshPort > 65535 || !Number.isFinite(config.sshPort)) {
    issues.push({
      field: 'sshPort',
      severity: 'error',
      message: 'El puerto SSH debe estar entre 1 y 65535.',
      section: 'instalador',
    });
  }

  if (isPlaceholderSshHost(config.sshHost)) {
    issues.push({
      field: 'sshHost',
      severity: 'warning',
      message: 'Los comandos SSH/SCP usan IP_DE_TU_VPS como marcador de posición.',
      section: 'instalador',
    });
  }

  if (isPlaceholderGithubUser(config.githubUser)) {
    issues.push({
      field: 'githubUser',
      severity: 'warning',
      message: 'Configura tu usuario de GitHub para completar los enlaces git clone y README.md.',
      section: 'github',
    });
  } else if (!/^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,38})$/.test(config.githubUser.trim())) {
    issues.push({
      field: 'githubUser',
      severity: 'error',
      message: 'El usuario de GitHub no tiene un formato válido.',
      section: 'github',
    });
  }

  if (!/^[a-zA-Z0-9._-]+$/.test(config.githubRepo.trim())) {
    issues.push({
      field: 'githubRepo',
      severity: 'error',
      message: 'El nombre del repositorio solo puede contener letras, números, puntos, guiones y guiones bajos.',
      section: 'github',
    });
  }

  for (const ep of config.endpoints) {
    if (!ep.host.trim()) {
      issues.push({
        field: `endpoint-${ep.id}`,
        severity: 'error',
        message: `El destino "${ep.label}" no tiene host o dirección IP.`,
        section: 'red',
      });
    }
    if (!Number.isInteger(ep.port) || ep.port < 1 || ep.port > 65535) {
      issues.push({
        field: `endpoint-${ep.id}`,
        severity: 'error',
        message: `El puerto de "${ep.label}" debe ser un entero entre 1 y 65535.`,
        section: 'red',
      });
    }
  }

  return issues;
}
