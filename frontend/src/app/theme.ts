import { createTheme } from '@mui/material/styles';

export const theme = createTheme({
  palette: {
    primary: { main: '#30553e' },
    warning: { main: '#954807', contrastText: '#ffffff' },
    background: { default: '#f6f7f3', paper: '#ffffff' },
    text: { primary: '#1c2820', secondary: '#546258' },
    divider: '#e0e6df',
  },
  typography: {
    fontFamily: '"Manrope Variable", system-ui, sans-serif',
    button: { fontWeight: 800, textTransform: 'none' },
  },
  shape: { borderRadius: 12 },
  components: {
    MuiButton: { defaultProps: { disableElevation: true } },
  },
});
