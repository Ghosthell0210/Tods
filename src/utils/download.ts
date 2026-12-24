import JSZip from 'jszip';
import {GeneratedArtifact} from '../types/deploy';

export async function copyTextToClipboard(text: string): Promise<boolean> {
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // Fallback below
    }
  }

  try {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    textarea.setAttribute('readonly', 'true');
    textarea.style.position = 'fixed';
    textarea.style.top = '-9999px';
    textarea.style.left = '-9999px';
    document.body.appendChild(textarea);
    textarea.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(textarea);
    return ok;
  } catch {
    return false;
  }
}

export function downloadTextFile(filename: string, content: string): void {
  const blob = new Blob([content], {type: 'text/plain;charset=utf-8'});
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export async function downloadArtifactsZip(
  zipFilename: string,
  artifacts: GeneratedArtifact[],
  quickGuideText: string,
): Promise<void> {
  const zip = new JSZip();

  for (const artifact of artifacts) {
    zip.file(artifact.zipPath, artifact.content, {
      unixPermissions: artifact.executable ? '755' : '644',
    });
  }

  zip.file('GUIA_RAPIDA.txt', quickGuideText, {unixPermissions: '644'});

  const blob = await zip.generateAsync({
    type: 'blob',
    platform: 'UNIX',
  });

  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = zipFilename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  setTimeout(() => URL.revokeObjectURL(url), 1500);
}
